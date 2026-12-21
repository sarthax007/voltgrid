package com.ev.charging.shared.kafka.events;

import java.time.Instant;

public record StationUpdatedEvent(
        Long stationId,
        Long operatorId,
        String action,
        Instant updatedAt) {
}
