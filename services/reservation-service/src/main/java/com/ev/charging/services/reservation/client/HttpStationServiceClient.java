package com.ev.charging.services.reservation.client;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;

/**
 * HTTP client calling {@code station-service} ({@code GET /v1/stations/{stationId}}).
 */
@Component
public class HttpStationServiceClient implements StationServiceClient {

    private final RestClient stationRestClient;

    public HttpStationServiceClient(@Qualifier("stationRestClient") RestClient stationRestClient) {
        this.stationRestClient = stationRestClient;
    }

    @Override
    public StationChargerValidation validateAndQuote(Long stationId, Long chargerId) {
        StationDetailPayload station;
        try {
            station = stationRestClient.get()
                    .uri("/v1/stations/{stationId}", stationId)
                    .retrieve()
                    .body(StationDetailPayload.class);
        } catch (RestClientResponseException ex) {
            if (ex.getStatusCode() == HttpStatus.NOT_FOUND) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Station not found: " + stationId);
            }
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Station service returned error: " + ex.getStatusCode());
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to reach station-service for station " + stationId);
        }

        if (station == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Station not found: " + stationId);
        }
        if (!station.active()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Station is inactive: " + stationId);
        }

        ChargerPayload charger = station.chargers() == null ? null : station.chargers().stream()
                .filter(c -> chargerId.equals(c.id()))
                .findFirst()
                .orElse(null);
        if (charger == null) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Charger " + chargerId + " not found on station " + stationId);
        }

        BigDecimal quotedPrice = (station.activeTariff() != null && station.activeTariff().basePricePerKwh() != null)
                ? station.activeTariff().basePricePerKwh()
                : BigDecimal.valueOf(station.pricePerKwh());

        return new StationChargerValidation(
                station.id(),
                charger.id(),
                station.active(),
                charger.status(),
                quotedPrice);
    }

    private record StationDetailPayload(
            Long id,
            boolean active,
            double pricePerKwh,
            List<ChargerPayload> chargers,
            TariffPayload activeTariff) {
    }

    private record ChargerPayload(Long id, String status) {
    }

    private record TariffPayload(Long id, BigDecimal basePricePerKwh) {
    }
}
