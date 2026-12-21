package com.ev.charging.shared.kafka.events;

import java.time.Instant;

public record ChargerStatusUpdatedEvent(
        String chargerId,
        Long stationId,
        String status,
        int freeSlots,
        Instant updatedAt) {
}
