package com.ev.charging.services.pricing.dto;

import com.ev.charging.services.pricing.model.PricingStrategyType;

import java.math.BigDecimal;
import java.time.Instant;

public record PricingQuoteResponse(
        String quoteId,
        Long chargerId,
        Long stationId,
        Long operatorId,
        PricingStrategyType strategyUsed,
        BigDecimal basePricePerKwh,
        BigDecimal multiplier,
        boolean surgeCapped,
        BigDecimal quotedPricePerKwh,
        BigDecimal sessionFee,
        BigDecimal idleFeePerMin,
        int freeIdleMinutes,
        BigDecimal gstRate,
        BigDecimal estimatedKwh,
        BigDecimal estimatedEnergyAmount,
        BigDecimal estimatedIdleFee,
        BigDecimal subtotalAmount,
        BigDecimal taxAmount,
        BigDecimal totalEstimatedAmount,
        String currency,
        String tariffCacheTier,
        Instant quotedAt,
        Instant validUntil) {
}
