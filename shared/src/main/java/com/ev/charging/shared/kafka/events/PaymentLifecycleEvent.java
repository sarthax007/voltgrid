package com.ev.charging.shared.kafka.events;

public record PaymentLifecycleEvent(
        Long paymentId,
        Long reservationId,
        String userId,
        String status,
        double amount,
        String currency,
        String gatewayRef) {
}
