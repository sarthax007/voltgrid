package com.ev.charging.services.availability.dto;

import com.ev.charging.services.availability.model.ChargerAvailabilityStatus;

import java.time.Instant;

public record ChargerAvailabilityDto(
        String chargerId,
        ChargerAvailabilityStatus status,
        int freeSlots,
        Instant updatedAt,
        boolean stale) {

    public static ChargerAvailabilityDto unknown(String chargerId) {
        return new ChargerAvailabilityDto(chargerId, ChargerAvailabilityStatus.UNKNOWN, 0, null, true);
    }
}
