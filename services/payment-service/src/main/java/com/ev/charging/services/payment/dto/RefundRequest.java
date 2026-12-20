package com.ev.charging.services.payment.dto;

import jakarta.validation.constraints.DecimalMin;

import java.math.BigDecimal;

public record RefundRequest(
        @DecimalMin(value = "0.01", message = "amount must be >= 0.01")
        BigDecimal amount,
        String reason) {
}
