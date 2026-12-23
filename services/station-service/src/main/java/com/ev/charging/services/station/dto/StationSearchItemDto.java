package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Station;

import java.util.List;

public record StationSearchItemDto(
        Long id,
        String externalId,
        String name,
        String address,
        String geohash,
        double latitude,
        double longitude,
        double distanceKm,
        String operatorId,
        String operatorName,
        Station.ConnectorStatus status,
        double pricePerKwh,
        List<ConnectorSummaryDto> connectors,
        TariffDto activeTariff,
        String accessType) {

    public StationSearchItemDto(
            Long id,
            String externalId,
            String name,
            String address,
            String geohash,
            double latitude,
            double longitude,
            double distanceKm,
            String operatorId,
            String operatorName,
            Station.ConnectorStatus status,
            double pricePerKwh,
            List<ConnectorSummaryDto> connectors,
            TariffDto activeTariff) {
        this(
                id,
                externalId,
                name,
                address,
                geohash,
                latitude,
                longitude,
                distanceKm,
                operatorId,
                operatorName,
                status,
                pricePerKwh,
                connectors,
                activeTariff,
                "public");
    }
}
