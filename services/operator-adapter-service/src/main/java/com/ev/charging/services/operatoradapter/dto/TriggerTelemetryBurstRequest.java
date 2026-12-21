package com.ev.charging.services.operatoradapter.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record TriggerTelemetryBurstRequest(
        @NotBlank String chargerId,
        @Min(1) @Max(50) int steps,
        @Min(1) @Max(3600) int stepSeconds,
        String traceId) {
}
