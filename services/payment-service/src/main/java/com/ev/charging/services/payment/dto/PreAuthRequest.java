package com.ev.charging.services.payment.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record PreAuthRequest(
        @NotNull(message = "reservationId is required")
        Long reservationId,
        @NotBlank(message = "userId is required")
        String userId,
        @NotNull(message = "amount is required")
        @DecimalMin(value = "0.01", message = "amount must be >= 0.01")
        BigDecimal amount,
        String currency,
        String paymentMethodToken) {
}
