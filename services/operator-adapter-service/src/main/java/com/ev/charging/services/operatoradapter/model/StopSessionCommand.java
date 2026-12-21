package com.ev.charging.services.operatoradapter.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record StopSessionCommand(
        @NotNull Long sessionId,
        @NotBlank String chargerId,
        String operatorCode,
        String operatorSessionRef,
        String traceId) {
}
