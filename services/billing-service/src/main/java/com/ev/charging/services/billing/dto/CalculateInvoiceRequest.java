package com.ev.charging.services.billing.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record CalculateInvoiceRequest(
        @NotNull Long sessionId,
        Long reservationId,
        @NotBlank String userId,
        Long operatorId,
        Long paymentId,
        @NotNull @DecimalMin("0.0") BigDecimal energyKwh,
        BigDecimal unitPricePerKwh,
        BigDecimal sessionFee,
        @Min(0) Integer idleMinutes,
        @Min(0) Integer freeIdleMinutes,
        BigDecimal idleFeePerMin,
        BigDecimal gstRate,
        BigDecimal commissionPct,
        String currency) {
}
