package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Charger;

import java.time.Instant;

public record ChargerDto(
        Long id,
        Long stationId,
        String externalRef,
        Charger.ConnectorType connectorType,
        int powerKw,
        Charger.ChargerStatus status,
        Instant createdAt) {

    public static ChargerDto from(Charger charger) {
        return new ChargerDto(
                charger.getId(),
                charger.getStationId(),
                charger.getExternalRef(),
                charger.getConnectorType(),
                charger.getPowerKw(),
                charger.getStatus(),
                charger.getCreatedAt());
    }
}
