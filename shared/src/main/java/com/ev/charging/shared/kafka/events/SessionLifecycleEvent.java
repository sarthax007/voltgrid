package com.ev.charging.shared.kafka.events;

public record SessionLifecycleEvent(
        Long sessionId,
        Long reservationId,
        Long chargerId,
        String userId,
        String status,
        Double energyKwh) {
}
