package com.fiscora.dto.payment;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record CreateOrderRequest(

        @NotNull(message = "Account is required")
        Long accountId,

        @NotNull(message = "Amount is required")
        @DecimalMin(value = "1.00", message = "Minimum top-up is ₹1")
        @DecimalMax(value = "100000.00", message = "Maximum top-up is ₹1,00,000")
        @Digits(integer = 6, fraction = 2, message = "Amount can have at most 2 decimal places")
        BigDecimal amount
) {
}