package com.ev.charging.services.reservation.client;

import java.math.BigDecimal;

/**
 * Downstream client for validating stations, chargers, and active tariffs in {@code station-service}.
 */
public interface StationServiceClient {

    StationChargerValidation validateAndQuote(Long stationId, Long chargerId);

    record StationChargerValidation(
            Long stationId,
            Long chargerId,
            boolean stationActive,
            String chargerStatus,
            BigDecimal pricePerKwh) {
    }
}
