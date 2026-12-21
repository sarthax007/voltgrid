package com.ev.charging.shared.kafka.events;

import java.time.Instant;

public record MeterValueEvent(
        Long sessionId,
        String chargerId,
        String operatorCode,
        double powerKw,
        double energyKwh,
        double voltageV,
        double currentA,
        int socPercent,
        Instant recordedAt) {
}
