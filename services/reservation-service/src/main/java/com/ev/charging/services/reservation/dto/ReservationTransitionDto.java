package com.ev.charging.services.reservation.dto;

import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.model.ReservationTransition;

import java.time.Instant;

public record ReservationTransitionDto(
        Long id,
        ReservationStatus fromStatus,
        ReservationStatus toStatus,
        String reason,
        String actor,
        Instant transitionedAt) {

    public static ReservationTransitionDto from(ReservationTransition transition) {
        return new ReservationTransitionDto(
                transition.getId(),
                transition.getFromStatus(),
                transition.getToStatus(),
                transition.getReason(),
                transition.getActor(),
                transition.getTransitionedAt());
    }
}
