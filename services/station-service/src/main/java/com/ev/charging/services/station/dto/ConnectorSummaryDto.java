package com.ev.charging.services.station.dto;

public record ConnectorSummaryDto(
        String connectorType,
        int maxPowerKw,
        int chargerCount) {
}
