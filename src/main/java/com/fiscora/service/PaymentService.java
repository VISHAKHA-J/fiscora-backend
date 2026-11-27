package com.fiscora.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fiscora.dto.payment.CreateOrderRequest;
import com.fiscora.dto.payment.CreateOrderResponse;
import com.fiscora.dto.payment.PaymentResponse;
import com.fiscora.dto.payment.VerifyPaymentRequest;
import com.fiscora.dto.transaction.TransactionRequest;
import com.fiscora.dto.transaction.TransactionResponse;
import com.fiscora.entity.Account;
import com.fiscora.entity.Category;
import com.fiscora.entity.PaymentOrder;
import com.fiscora.entity.User;
import com.fiscora.enums.CategoryType;
import com.fiscora.enums.PaymentStatus;
import com.fiscora.exception.AccountNotFoundException;
import com.fiscora.exception.InvalidPaymentSignatureException;
import com.fiscora.exception.PaymentNotFoundException;
import com.fiscora.repository.AccountRepository;
import com.fiscora.repository.CategoryRepository;
import com.fiscora.repository.PaymentOrderRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
public class PaymentService {

    private static final String TOP_UP_CATEGORY = "Razorpay top-up";

    private final PaymentOrderRepository paymentOrderRepository;
    private final AccountRepository accountRepository;
    private final CategoryRepository categoryRepository;
    private final TransactionService transactionService;
    private final RazorpayClient razorpayClient;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public PaymentService(PaymentOrderRepository paymentOrderRepository,
                          AccountRepository accountRepository,
                          CategoryRepository categoryRepository,
                          TransactionService transactionService,
                          RazorpayClient razorpayClient) {
        this.paymentOrderRepository = paymentOrderRepository;
        this.accountRepository = accountRepository;
        this.categoryRepository = categoryRepository;
        this.transactionService = transactionService;
        this.razorpayClient = razorpayClient;
    }

    // Step 1: make an order at Razorpay and remember it as CREATED.
    @Transactional
    public CreateOrderResponse createOrder(User user, CreateOrderRequest request) {
        Account account = accountRepository
                .findByAccountIdAndUser_UserId(request.accountId(), user.getUserId())
                .orElseThrow(() -> new AccountNotFoundException("Account not found"));

        BigDecimal amount = request.amount().setScale(2);
        long amountPaise = amount.movePointRight(2).longValueExact();
        String receipt = "fs_" + user.getUserId() + "_" + System.currentTimeMillis();

        String razorpayOrderId = razorpayClient.createOrder(amountPaise, receipt);

        paymentOrderRepository.save(PaymentOrder.builder()
                .user(user)
                .account(account)
                .amount(amount)
                .razorpayOrderId(razorpayOrderId)
                .status(PaymentStatus.CREATED)
                .build());

        return new CreateOrderResponse(razorpayOrderId, razorpayClient.getKeyId(), amountPaise, "INR", account.getName());
    }

    // Step 2: the browser reports a payment. Trust the signature, not the browser.
    @Transactional
    public PaymentResponse verify(User user, VerifyPaymentRequest request) {
        if (!razorpayClient.isValidPaymentSignature(
                request.razorpayOrderId(), request.razorpayPaymentId(), request.razorpaySignature())) {
            throw new InvalidPaymentSignatureException("Payment verification failed");
        }

        // 404 for "unknown order" and "someone else's order" alike.
        PaymentOrder order = paymentOrderRepository.lockByRazorpayOrderId(request.razorpayOrderId())
                .filter(found -> found.getUser().getUserId().equals(user.getUserId()))
                .orElseThrow(() -> new PaymentNotFoundException("Payment not found"));

        settle(order, request.razorpayPaymentId());
        return PaymentResponse.from(order);
    }

    // Step 3 (backup): Razorpay tells us directly, even if the browser tab was closed.
    @Transactional
    public void handleWebhook(String rawBody, String signature) {
        if (!razorpayClient.isValidWebhookSignature(rawBody, signature)) {
            throw new InvalidPaymentSignatureException("Invalid webhook signature");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (JsonProcessingException e) {
            throw new InvalidPaymentSignatureException("Malformed webhook body");
        }

        String event = root.path("event").asText("");
        JsonNode payload = root.path("payload");
        JsonNode payment = payload.path("payment").path("entity");

        String orderId = payment.path("order_id").asText("");
        if (orderId.isBlank()) {
            orderId = payload.path("order").path("entity").path("id").asText("");
        }
        String paymentId = payment.path("id").asText("");
        if (orderId.isBlank()) {
            return; // not about an order we can match
        }

        Optional<PaymentOrder> found = paymentOrderRepository.lockByRazorpayOrderId(orderId);
        if (found.isEmpty()) {
            log.info("Webhook {} for unknown order {}", event, orderId);
            return; // answer 200 so Razorpay does not keep retrying
        }
        PaymentOrder order = found.get();

        switch (event) {
            case "payment.captured", "order.paid" -> settle(order, paymentId);
            case "payment.failed" -> {
                // Never downgrade a paid order. A failed attempt can still be retried and paid later.
                if (order.getStatus() == PaymentStatus.CREATED) {
                    order.setStatus(PaymentStatus.FAILED);
                    order.setRazorpayPaymentId(blankToNull(paymentId));
                }
            }
            default -> log.debug("Ignoring webhook event {}", event);
        }
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> list(User user) {
        return paymentOrderRepository
                .findByUser_UserIdAndStatusInOrderByCreatedAtDesc(
                        user.getUserId(), List.of(PaymentStatus.PAID, PaymentStatus.FAILED))
                .stream()
                .map(PaymentResponse::from)
                .toList();
    }

    // Marks the order paid and credits the account, once. Safe to call any number of times.
    // The caller must hold the row lock (lockByRazorpayOrderId) inside a transaction.
    private void settle(PaymentOrder order, String paymentId) {
        if (order.getStatus() == PaymentStatus.PAID) {
            return;
        }

        TransactionResponse credit = creditAccount(order, paymentId);

        order.setStatus(PaymentStatus.PAID);
        order.setRazorpayPaymentId(blankToNull(paymentId));
        order.setPaidAt(LocalDateTime.now());
        order.setTransactionId(credit.id());
    }

    // The top-up is recorded as income, so balances, dashboard and trend update by themselves.
    private TransactionResponse creditAccount(PaymentOrder order, String paymentId) {
        User user = order.getUser();

        Category category = categoryRepository
                .findByUser_UserIdAndNameIgnoreCase(user.getUserId(), TOP_UP_CATEGORY)
                .map(existing -> {
                    if (existing.getType() != CategoryType.INCOME) {
                        throw new IllegalStateException(
                                "A category named \"" + TOP_UP_CATEGORY + "\" exists but is not an income category");
                    }
                    return existing;
                })
                .orElseGet(() -> categoryRepository.save(Category.builder()
                        .user(user)
                        .name(TOP_UP_CATEGORY)
                        .type(CategoryType.INCOME)
                        .build()));

        String note = paymentId == null || paymentId.isBlank() ? "Razorpay top-up" : "Razorpay payment " + paymentId;

        return transactionService.create(user, new TransactionRequest(
                order.getAccount().getAccountId(),
                category.getCategoryId(),
                order.getAmount(),
                LocalDate.now(),
                note
        ));
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value;
    }
}