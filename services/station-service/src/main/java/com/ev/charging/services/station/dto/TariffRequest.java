package com.ev.charging.services.station.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;

public record TariffRequest(
        @NotNull(message = "operatorId is required")
        Long operatorId,

        Long stationId,
        Long chargerId,

        @NotNull(message = "basePricePerKwh is required")
        @DecimalMin(value = "0.0", message = "basePricePerKwh must be >= 0")
        BigDecimal basePricePerKwh,

        @DecimalMin(value = "0.0", message = "idleFeePerMin must be >= 0")
        BigDecimal idleFeePerMin,

        @NotNull(message = "validFrom is required")
        Instant validFrom,

        Instant validTo) {
}
