package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Station;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record StationRequest(
        @NotBlank(message = "externalId is required")
        String externalId,

        @NotBlank(message = "name is required")
        String name,

        String address,

        @NotNull(message = "latitude is required")
        @DecimalMin(value = "-90.0", message = "latitude must be >= -90")
        @DecimalMax(value = "90.0", message = "latitude must be <= 90")
        Double latitude,

        @NotNull(message = "longitude is required")
        @DecimalMin(value = "-180.0", message = "longitude must be >= -180")
        @DecimalMax(value = "180.0", message = "longitude must be <= 180")
        Double longitude,

        @NotNull(message = "connectorType is required")
        Station.ConnectorType connectorType,

        @NotNull(message = "powerKw is required")
        @Min(value = 1, message = "powerKw must be >= 1")
        Integer powerKw,

        @NotNull(message = "pricePerKwh is required")
        @DecimalMin(value = "0.0", message = "pricePerKwh must be >= 0")
        Double pricePerKwh,

        @NotNull(message = "operatorId is required")
        Long operatorId,

        Boolean active,
        Station.ConnectorStatus status) {
}
