package com.fiscora.dto.payment;

import com.fiscora.entity.PaymentOrder;
import com.fiscora.enums.PaymentStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PaymentResponse(
        Long id,
        String razorpayOrderId,
        String razorpayPaymentId,
        BigDecimal amount,
        PaymentStatus status,
        Long accountId,
        String accountName,
        LocalDateTime createdAt,
        LocalDateTime paidAt
) {
    public static PaymentResponse from(PaymentOrder order) {
        return new PaymentResponse(
                order.getPaymentOrderId(),
                order.getRazorpayOrderId(),
                order.getRazorpayPaymentId(),
                order.getAmount(),
                order.getStatus(),
                order.getAccount().getAccountId(),
                order.getAccount().getName(),
                order.getCreatedAt(),
                order.getPaidAt()
        );
    }
}