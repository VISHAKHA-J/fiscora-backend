package com.fiscora.controller;

import com.fiscora.dto.payment.CreateOrderRequest;
import com.fiscora.dto.payment.CreateOrderResponse;
import com.fiscora.dto.payment.PaymentResponse;
import com.fiscora.dto.payment.VerifyPaymentRequest;
import com.fiscora.entity.User;
import com.fiscora.service.PaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/payments")
public class PaymentController {

    private final PaymentService paymentService;

    public PaymentController(PaymentService paymentService) {
        this.paymentService = paymentService;
    }

    @PostMapping("/orders")
    public ResponseEntity<CreateOrderResponse> createOrder(@AuthenticationPrincipal User user,
                                                           @Valid @RequestBody CreateOrderRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(paymentService.createOrder(user, request));
    }

    @PostMapping("/verify")
    public PaymentResponse verify(@AuthenticationPrincipal User user,
                                  @Valid @RequestBody VerifyPaymentRequest request) {
        return paymentService.verify(user, request);
    }

    // Paid and failed payments, newest first.
    @GetMapping
    public List<PaymentResponse> list(@AuthenticationPrincipal User user) {
        return paymentService.list(user);
    }

    // Called by Razorpay, not by the browser: no JWT. The body must stay RAW (a String), because the
    // signature is computed over the exact bytes Razorpay sent.
    @PostMapping("/webhook")
    public ResponseEntity<Void> webhook(@RequestBody String payload,
                                        @RequestHeader("X-Razorpay-Signature") String signature) {
        paymentService.handleWebhook(payload, signature);
        return ResponseEntity.ok().build();
    }
}