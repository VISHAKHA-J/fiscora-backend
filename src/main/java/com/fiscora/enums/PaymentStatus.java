package com.fiscora.enums;

public enum PaymentStatus {
    CREATED,   // order made, not paid yet
    PAID,      // verified and credited
    FAILED     // Razorpay reported a failed attempt
}