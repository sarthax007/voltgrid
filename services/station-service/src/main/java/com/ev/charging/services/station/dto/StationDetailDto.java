package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Station;

import java.time.Instant;
import java.util.List;

public record StationDetailDto(
        Long id,
        String externalId,
        String name,
        String address,
        String geohash,
        double latitude,
        double longitude,
        String operatorId,
        Long operatorPk,
        String operatorName,
        boolean active,
        Station.ConnectorStatus status,
        double pricePerKwh,
        List<ChargerDto> chargers,
        List<ConnectorSummaryDto> connectors,
        TariffDto activeTariff,
        Instant createdAt) {
}
