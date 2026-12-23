package com.ev.charging.services.station.controller;

import com.ev.charging.services.model.Station;
import com.ev.charging.services.station.dto.ChargerDto;
import com.ev.charging.services.station.dto.ChargerRequest;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationRequest;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.security.StationUserPrincipal;
import com.ev.charging.services.station.service.GlobalOverpassEvService;
import com.ev.charging.services.station.service.StationGeoSearchService;
import com.ev.charging.services.station.service.StationManagementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/stations")
@RequiredArgsConstructor
public class StationController {

    private final StationManagementService managementService;
    private final StationGeoSearchService geoSearchService;
    private final GlobalOverpassEvService globalOverpassEvService;

    @RequestMapping(value = "/search", method = RequestMethod.GET)
    public StationSearchPageDto searchStations(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "10.0") double radiusKm,
            @RequestParam(required = false) Station.ConnectorType connector,
            @RequestParam(required = false) Integer minPowerKw,
            @RequestParam(required = false) Double minPrice,
            @RequestParam(required = false) Double maxPrice,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return geoSearchService.search(
                lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size);
    }

    @RequestMapping(value = "/nearby", method = RequestMethod.GET)
    public StationSearchPageDto nearbyStations(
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

    @RequestMapping(value = "/{stationId}", method = RequestMethod.GET)
    public StationDetailDto getDetail(@PathVariable Long stationId) {
        return managementService.getStationDetail(stationId);
    }

    @RequestMapping(method = RequestMethod.POST)
    public ResponseEntity<StationDetailDto> createStation(
            @Valid @RequestBody StationRequest request,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(managementService.createStation(request, principal));
    }

    @RequestMapping(value = "/{stationId}", method = RequestMethod.PUT)
    public StationDetailDto updateStation(
            @PathVariable Long stationId,
            @Valid @RequestBody StationRequest request,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return managementService.updateStation(stationId, request, principal);
    }

    @RequestMapping(value = "/{stationId}", method = RequestMethod.DELETE)
    public ResponseEntity<Void> deleteStation(
            @PathVariable Long stationId,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        managementService.deleteStation(stationId, principal);
        return ResponseEntity.noContent().build();
    }

    @RequestMapping(value = "/{stationId}/chargers", method = RequestMethod.POST)
    public ResponseEntity<ChargerDto> addCharger(
            @PathVariable Long stationId,
            @Valid @RequestBody ChargerRequest request,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(managementService.addCharger(stationId, request, principal));
    }

    @RequestMapping(value = "/{stationId}/chargers/{chargerId}", method = RequestMethod.PUT)
    public ChargerDto updateCharger(
            @PathVariable Long stationId,
            @PathVariable Long chargerId,
            @Valid @RequestBody ChargerRequest request,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return managementService.updateCharger(stationId, chargerId, request, principal);
    }

    @RequestMapping(value = "/{stationId}/chargers/{chargerId}", method = RequestMethod.DELETE)
    public ResponseEntity<Void> deleteCharger(
            @PathVariable Long stationId,
            @PathVariable Long chargerId,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        managementService.deleteCharger(stationId, chargerId, principal);
        return ResponseEntity.noContent().build();
    }
}
