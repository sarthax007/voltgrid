package com.ev.charging.services.operatoradapter.model;

import java.time.Instant;

public record MeterReadingSnapshot(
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
