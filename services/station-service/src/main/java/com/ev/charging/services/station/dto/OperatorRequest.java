package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Operator;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record OperatorRequest(
        @NotBlank(message = "operatorCode is required")
        String operatorCode,

        @NotBlank(message = "name is required")
        String name,

        @NotNull(message = "apiType is required")
        Operator.ApiType apiType,

        @DecimalMin(value = "0.0", message = "commissionPct must be >= 0")
        @DecimalMax(value = "100.0", message = "commissionPct must be <= 100")
        BigDecimal commissionPct,

        Operator.OperatorStatus status) {
}
