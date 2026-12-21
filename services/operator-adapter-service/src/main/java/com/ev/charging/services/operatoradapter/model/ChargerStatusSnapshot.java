package com.ev.charging.services.operatoradapter.model;

import java.time.Instant;

public record ChargerStatusSnapshot(
        String chargerId,
        Long stationId,
        String operatorCode,
        OperatorProtocol protocol,
        NormalizedChargerStatus status,
        int freeSlots,
        String rawStatus,
        double powerKw,
        double voltageV,
        Instant updatedAt) {
}
