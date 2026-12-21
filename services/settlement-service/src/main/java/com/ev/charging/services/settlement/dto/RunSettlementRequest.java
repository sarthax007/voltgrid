package com.ev.charging.services.settlement.dto;

import jakarta.validation.constraints.NotNull;

import java.time.Instant;

public record RunSettlementRequest(
        @NotNull Instant periodStart,
        @NotNull Instant periodEnd,
        Long operatorId) {
}
