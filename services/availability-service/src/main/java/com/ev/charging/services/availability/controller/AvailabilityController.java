package com.ev.charging.services.availability.controller;

import com.ev.charging.services.availability.dto.BatchAvailabilityResponse;
import com.ev.charging.services.availability.dto.BatchStatusUpdateRequest;
import com.ev.charging.services.availability.dto.ChargerAvailabilityDto;
import com.ev.charging.services.availability.dto.ChargerStatusUpdateRequest;
import com.ev.charging.services.availability.service.AvailabilityService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/availability", "/v1/availability"})
@RequiredArgsConstructor
public class AvailabilityController {

    private final AvailabilityService availabilityService;

    @GetMapping
    public BatchAvailabilityResponse getBatch(@RequestParam List<String> chargerIds) {
        return availabilityService.getBatchAvailability(chargerIds);
    }

    @GetMapping("/{chargerId}")
    public ChargerAvailabilityDto getSingle(@PathVariable String chargerId) {
        return availabilityService.getSingleAvailability(chargerId);
    }

    @PostMapping("/status")
    public ChargerAvailabilityDto updateStatus(@Valid @RequestBody ChargerStatusUpdateRequest request) {
        return availabilityService.updateStatus(request);
    }

    @PutMapping("/chargers/{chargerId}")
    public ChargerAvailabilityDto updateChargerStatus(
            @PathVariable String chargerId,
            @Valid @RequestBody ChargerStatusUpdateRequest request) {
        ChargerStatusUpdateRequest normalized = new ChargerStatusUpdateRequest(
                chargerId,
                request.status(),
                request.freeSlots(),
                request.ttlSeconds());
        return availabilityService.updateStatus(normalized);
    }

    @PostMapping("/status/batch")
    public List<ChargerAvailabilityDto> updateBatch(@Valid @RequestBody BatchStatusUpdateRequest request) {
        return availabilityService.updateStatusesBatch(request.updates());
    }
}
