package com.ev.charging.services.station.dto;

import java.util.List;

public record StationSearchPageDto(
        List<StationSearchItemDto> items,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean hasNext,
        List<String> geohashPrefixes) {
}
