package com.ev.charging.services.operatoradapter.dto;

import jakarta.validation.constraints.NotBlank;

public record InjectFaultRequest(
        @NotBlank String faultCode,
        String traceId) {
}
