package com.ev.charging.services.availability.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record BatchStatusUpdateRequest(
        @NotEmpty(message = "updates must not be empty")
        @Size(max = 1000, message = "updates batch size must not exceed 1000")
        List<@Valid ChargerStatusUpdateRequest> updates) {
}
