package com.ev.charging.services.payment.dto;

public record WebhookAckResponse(
        String eventId,
        String gatewayRef,
        String status,
        boolean processed) {
}
