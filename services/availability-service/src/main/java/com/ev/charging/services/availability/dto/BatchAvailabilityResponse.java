package com.ev.charging.services.availability.dto;

import java.util.List;

public record BatchAvailabilityResponse(
        List<ChargerAvailabilityDto> items,
        int totalRequested,
        int knownCount,
        int unknownCount) {
}
