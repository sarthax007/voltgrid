package com.ev.charging.services.operatoradapter.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record StartSessionCommand(
        @NotNull Long sessionId,
        @NotBlank String chargerId,
        String operatorCode,
        @NotBlank String idTag,
        String traceId) {
}
