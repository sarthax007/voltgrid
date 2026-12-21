package com.ev.charging.services.session.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public record IngestMeterReadingRequest(
        @NotNull @DecimalMin("0.0") BigDecimal kwh,
        @NotNull @DecimalMin("0.0") BigDecimal powerKw,
        BigDecimal voltageV,
        BigDecimal currentA,
        @Min(0) @Max(100) Integer socPercent,
        Long seqNo,
        Instant recordedAt,
        String eventId,
        String traceId) {
}
