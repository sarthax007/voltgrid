package com.ev.charging.services.reservation.dto;

public record CancelReservationRequest(
        String reason,
        String actor) {
}
