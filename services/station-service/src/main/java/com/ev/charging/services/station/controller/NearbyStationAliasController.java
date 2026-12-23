package com.ev.charging.services.station.controller;

import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.service.GlobalOverpassEvService;
import com.ev.charging.services.station.service.StationManagementService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Exposes public `/api/v1/stations/nearby` and `/api/v1/stations/{stationId}` aliases alongside
 * the internal `/v1/stations/**` routes.
 */
@RestController
@RequestMapping("/api/v1/stations")
@RequiredArgsConstructor
public class NearbyStationAliasController {

    private final GlobalOverpassEvService globalOverpassEvService;
    private final StationManagementService managementService;

    @GetMapping("/nearby")
    public StationSearchPageDto nearby(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "10.0") double radiusKm,
            @RequestParam(required = false) String connector,
            @RequestParam(required = false) Integer minPowerKw,
            @RequestParam(required = false) Double minPrice,
            @RequestParam(required = false) Double maxPrice,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        return globalOverpassEvService.searchNearby(
                lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size);
    }

    @GetMapping("/{stationId}")
    public StationDetailDto detail(@PathVariable Long stationId) {
        return managementService.getStationDetail(stationId);
    }
}
