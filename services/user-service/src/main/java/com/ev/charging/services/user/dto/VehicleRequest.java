package com.ev.charging.services.user.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record VehicleRequest(
        String make,
        String model,
        String licensePlate,

        @NotBlank(message = "connectorType is required")
        String connectorType,

        @NotNull(message = "batteryKwh is required")
        @DecimalMin(value = "0.1", message = "batteryKwh must be greater than 0")
        BigDecimal batteryKwh) {
}
