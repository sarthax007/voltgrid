package com.ev.charging.services.operatoradapter.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

public record SimulatorStatusChangeRequest(
        @NotBlank String rawStatus,
        @Min(0) Double powerKw,
        @Min(0) Integer freeSlots,
        String traceId) {
}
