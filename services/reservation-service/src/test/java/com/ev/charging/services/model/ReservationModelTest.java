package com.ev.charging.services.model;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class ReservationModelTest {

    @Test
    void reservationFactoryInitializesPendingPayment() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 20, 12, 0);
        Reservation reservation = Reservation.of("idem-r1", 10L, "user-1", start, start.plusMinutes(30));

        assertThat(reservation.getStatus()).isEqualTo(Reservation.ReservationStatus.PENDING_PAYMENT);
        assertThat(reservation.getChargerId()).isEqualTo(10L);
    }
}
