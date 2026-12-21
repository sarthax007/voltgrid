package com.ev.charging.services.operatoradapter.model;

import java.time.Instant;

public record StartSessionResult(
        boolean accepted,
        boolean fallback,
        String operatorCode,
        OperatorProtocol protocol,
        String chargerId,
        Long sessionId,
        String operatorSessionRef,
        NormalizedChargerStatus normalizedStatus,
        String message,
        String traceId,
        Instant timestamp) {
}
