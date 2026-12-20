package com.ev.charging.services.user.dto;

import com.ev.charging.services.model.Vehicle;

import java.math.BigDecimal;
import java.time.Instant;

public record VehicleDto(
        Long id,
        Long userId,
        String make,
        String model,
        String licensePlate,
        Vehicle.ConnectorType connectorType,
        BigDecimal batteryKwh,
        Instant createdAt,
        Instant updatedAt) {

    public static VehicleDto from(Vehicle vehicle) {
        return new VehicleDto(
                vehicle.getId(),
                vehicle.getUserId(),
                vehicle.getMake(),
                vehicle.getModel(),
                vehicle.getLicensePlate(),
                vehicle.getConnectorType(),
                vehicle.getBatteryKwh(),
                vehicle.getCreatedAt(),
                vehicle.getUpdatedAt());
    }
}
