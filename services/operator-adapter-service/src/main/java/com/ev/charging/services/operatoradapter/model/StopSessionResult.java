package com.ev.charging.services.operatoradapter.model;

import java.time.Instant;

public record StopSessionResult(
        boolean accepted,
        boolean fallback,
        String operatorCode,
        OperatorProtocol protocol,
        String chargerId,
        Long sessionId,
        String operatorSessionRef,
        double finalEnergyKwh,
        NormalizedChargerStatus normalizedStatus,
        String message,
        String traceId,
        Instant timestamp) {
}
