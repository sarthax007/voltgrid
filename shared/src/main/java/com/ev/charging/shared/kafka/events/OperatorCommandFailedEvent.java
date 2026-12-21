package com.ev.charging.shared.kafka.events;

import java.time.Instant;

public record OperatorCommandFailedEvent(
        String operatorCode,
        String chargerId,
        Long sessionId,
        String command,
        String reason,
        Instant failedAt) {
}
