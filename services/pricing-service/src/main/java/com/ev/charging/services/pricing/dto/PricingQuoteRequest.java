package com.ev.charging.services.pricing.dto;

import com.ev.charging.services.pricing.model.PricingStrategyType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public record PricingQuoteRequest(
        @NotNull Long chargerId,
        Long stationId,
        PricingStrategyType strategy,
        @DecimalMin("0.0") BigDecimal estimatedKwh,
        @Min(0) Integer estimatedIdleMinutes,
        @DecimalMin("0.0") @DecimalMax("1.0") BigDecimal stationUtilisation,
        @Min(0) Integer recentDemandCount,
        Instant quoteTime) {
}
