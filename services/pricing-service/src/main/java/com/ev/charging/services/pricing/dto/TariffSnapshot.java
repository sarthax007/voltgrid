package com.ev.charging.services.pricing.dto;

import java.math.BigDecimal;
import java.time.Instant;

public record TariffSnapshot(
        Long chargerId,
        Long stationId,
        Long operatorId,
        BigDecimal basePricePerKwh,
        BigDecimal sessionFee,
        BigDecimal idleFeePerMin,
        int freeIdleMinutes,
        BigDecimal gstRate,
        String currency,
        String source,
        Instant resolvedAt) {
}
