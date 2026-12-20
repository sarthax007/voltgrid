package com.ev.charging.services.user.controller;

import com.ev.charging.services.user.dto.VehicleDto;
import com.ev.charging.services.user.dto.VehicleRequest;
import com.ev.charging.services.user.security.AuthenticatedUserPrincipal;
import com.ev.charging.services.user.service.VehicleService;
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

import java.util.List;

@RestController
@RequestMapping("/v1/vehicles")
@RequiredArgsConstructor
public class VehicleController {

    private final VehicleService vehicleService;

    @RequestMapping(value = "/connector-types", method = RequestMethod.GET)
    public List<String> connectorTypes() {
        return vehicleService.allowedConnectorTypes();
    }

    @RequestMapping(method = RequestMethod.GET)
    public List<VehicleDto> listMine(@AuthenticationPrincipal AuthenticatedUserPrincipal principal) {
        return vehicleService.listForUser(principal.userId());
    }

    @RequestMapping(method = RequestMethod.POST)
    public ResponseEntity<VehicleDto> addVehicle(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @Valid @RequestBody VehicleRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(vehicleService.create(principal.userId(), request));
    }

    @RequestMapping(value = "/{vehicleId}", method = RequestMethod.GET)
    public VehicleDto getOne(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @PathVariable Long vehicleId) {
        return vehicleService.getOwnedVehicle(principal.userId(), vehicleId);
    }

    @RequestMapping(value = "/{vehicleId}", method = RequestMethod.PUT)
    public VehicleDto editVehicle(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @PathVariable Long vehicleId,
            @Valid @RequestBody VehicleRequest request) {
        return vehicleService.update(principal.userId(), vehicleId, request);
    }

    @RequestMapping(value = "/{vehicleId}", method = RequestMethod.DELETE)
    public ResponseEntity<Void> removeVehicle(
            @AuthenticationPrincipal AuthenticatedUserPrincipal principal,
            @PathVariable Long vehicleId) {
        vehicleService.delete(principal.userId(), vehicleId);
        return ResponseEntity.noContent().build();
    }
}
