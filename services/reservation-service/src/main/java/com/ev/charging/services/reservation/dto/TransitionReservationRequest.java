package com.ev.charging.services.reservation.dto;

import com.ev.charging.services.model.Reservation.ReservationStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record TransitionReservationRequest(
        @NotNull(message = "targetStatus is required")
        ReservationStatus targetStatus,
        @NotBlank(message = "reason is required")
        String reason,
        String actor) {
}
