package com.ev.charging.services.reservation.client;

/**
 * Downstream client querying live charger status from {@code availability-service}.
 */
public interface AvailabilityServiceClient {

    ChargerLiveAvailability getChargerAvailability(Long chargerId);

    record ChargerLiveAvailability(
            String chargerId,
            String status,
            int freeSlots,
            boolean stale) {
    }
}
