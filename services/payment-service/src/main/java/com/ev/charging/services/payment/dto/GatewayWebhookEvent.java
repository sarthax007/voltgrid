package com.ev.charging.services.payment.dto;

import jakarta.validation.constraints.NotBlank;

import java.math.BigDecimal;

public record GatewayWebhookEvent(
        @NotBlank(message = "eventId is required")
        String eventId,
        @NotBlank(message = "gatewayRef is required")
        String gatewayRef,
        @NotBlank(message = "eventType is required")
        String eventType,
        String transactionId,
        BigDecimal amount,
        String failureReason) {
}
