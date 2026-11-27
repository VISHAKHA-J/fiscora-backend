package com.fiscora.dto.payment;

// Everything the Razorpay Checkout popup needs. The key id is public by design; the secret never leaves the server.
public record CreateOrderResponse(
        String razorpayOrderId,
        String keyId,
        long amountPaise,
        String currency,
        String accountName
) {
}