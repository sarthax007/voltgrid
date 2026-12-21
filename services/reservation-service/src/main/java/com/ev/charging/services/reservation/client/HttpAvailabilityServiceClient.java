package com.ev.charging.services.reservation.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * HTTP client calling {@code availability-service} ({@code GET /availability/{chargerId}}).
 */
@Slf4j
@Component
public class HttpAvailabilityServiceClient implements AvailabilityServiceClient {

    private final RestClient availabilityRestClient;

    public HttpAvailabilityServiceClient(@Qualifier("availabilityRestClient") RestClient availabilityRestClient) {
        this.availabilityRestClient = availabilityRestClient;
    }

    @Override
    public ChargerLiveAvailability getChargerAvailability(Long chargerId) {
        try {
            AvailabilityPayload payload = availabilityRestClient.get()
                    .uri("/availability/{chargerId}", chargerId)
                    .retrieve()
                    .body(AvailabilityPayload.class);
            if (payload == null) {
                return new ChargerLiveAvailability(chargerId.toString(), "UNKNOWN", 0, true);
            }
            return new ChargerLiveAvailability(
                    payload.chargerId(),
                    payload.status(),
                    payload.freeSlots(),
                    payload.stale());
        } catch (Exception ex) {
            log.warn("Availability service unreachable for chargerId={}; treating live status as UNKNOWN: {}",
                    chargerId, ex.getMessage());
            return new ChargerLiveAvailability(chargerId.toString(), "UNKNOWN", 0, true);
        }
    }

    private record AvailabilityPayload(
            String chargerId,
            String status,
            int freeSlots,
            boolean stale) {
    }
}
