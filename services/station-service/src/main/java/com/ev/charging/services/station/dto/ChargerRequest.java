package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Charger;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ChargerRequest(
        @NotBlank(message = "externalRef is required")
        String externalRef,

        @NotNull(message = "connectorType is required")
        Charger.ConnectorType connectorType,

        @NotNull(message = "powerKw is required")
        @Min(value = 1, message = "powerKw must be >= 1")
        Integer powerKw,

        Charger.ChargerStatus status) {
}
