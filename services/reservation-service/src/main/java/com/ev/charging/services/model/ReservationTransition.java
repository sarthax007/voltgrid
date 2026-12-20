package com.ev.charging.services.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/**
 * Audit entry capturing every reservation lifecycle state transition with timestamp and reason.
 */
@Entity
@Table(name = "reservation_transitions", schema = "reservation_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReservationTransition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reservation_id", nullable = false)
    private Long reservationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_status", length = 30)
    private Reservation.ReservationStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_status", nullable = false, length = 30)
    private Reservation.ReservationStatus toStatus;

    @Column(nullable = false, length = 500)
    private String reason;

    @Column(length = 120)
    private String actor;

    @Column(name = "transitioned_at", nullable = false, updatable = false)
    private Instant transitionedAt = Instant.now();
}
