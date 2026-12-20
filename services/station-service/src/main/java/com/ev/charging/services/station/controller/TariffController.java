package com.ev.charging.services.station.controller;

import com.ev.charging.services.station.dto.TariffDto;
import com.ev.charging.services.station.dto.TariffRequest;
import com.ev.charging.services.station.security.StationUserPrincipal;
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
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/tariffs")
@RequiredArgsConstructor
public class TariffController {

    private final StationManagementService managementService;

    @RequestMapping(method = RequestMethod.POST)
    public ResponseEntity<TariffDto> createTariff(
            @Valid @RequestBody TariffRequest request,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(managementService.createTariff(request, principal));
    }

    @RequestMapping(value = "/{tariffId}", method = RequestMethod.PUT)
    public TariffDto updateTariff(
            @PathVariable Long tariffId,
            @Valid @RequestBody TariffRequest request,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        return managementService.updateTariff(tariffId, request, principal);
    }

    @RequestMapping(value = "/{tariffId}", method = RequestMethod.DELETE)
    public ResponseEntity<Void> deleteTariff(
            @PathVariable Long tariffId,
            @AuthenticationPrincipal StationUserPrincipal principal) {
        managementService.deleteTariff(tariffId, principal);
        return ResponseEntity.noContent().build();
    }
}
