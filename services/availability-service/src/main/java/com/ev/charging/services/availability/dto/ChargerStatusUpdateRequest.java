package com.ev.charging.services.availability.dto;

import com.ev.charging.services.availability.model.ChargerAvailabilityStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record ChargerStatusUpdateRequest(
        @NotBlank(message = "chargerId is required")
        String chargerId,
        @NotNull(message = "status is required")
        ChargerAvailabilityStatus status,
        @Min(value = 0, message = "freeSlots must be >= 0")
        Integer freeSlots,
        @Min(value = 1, message = "ttlSeconds must be >= 1")
        @Max(value = 3600, message = "ttlSeconds must be <= 3600")
        Long ttlSeconds) {
}
