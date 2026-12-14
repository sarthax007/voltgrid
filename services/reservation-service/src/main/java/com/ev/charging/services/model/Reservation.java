package com.ev.charging.services.model;

import com.ev.charging.shared.model.EventEnvelope;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import java.util.UUID;
import java.time.Instant;
import java.time.LocalDateTime;

@Entity
@Table(name = "reservations")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    @Column(unique = true, nullable = false)
    private String idempotencyKey;

    @Column(name = "charger_id", nullable = false)
    private Long chargerId; // Reference to the charger/station slot

    @Column(nullable = false)
    private String userId; // User who made the reservation

    @Column(nullable = false)
    private LocalDateTime startTime;

    @Column(nullable = false)
    private LocalDateTime endTime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReservationStatus status;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt;

    // Factory method
    public static Reservation of(String idempotencyKey, Long chargerId, String userId,
                                  LocalDateTime startTime, LocalDateTime endTime) {
        Reservation r = new Reservation();
        r.setIdempotencyKey(idempotencyKey);
        r.setChargerId(chargerId);
        r.setUserId(userId);
        r.setStartTime(startTime);
        r.setEndTime(endTime);
        r.setStatus(ReservationStatus.PENDING_PAYMENT);
        return r;
    }

    public enum ReservationStatus {
        PENDING_PAYMENT,
        CONFIRMED,
        IN_PROGRESS,
        COMPLETED,
        CANCELLED,
        EXPIRED,
        NO_SHOW
    }
}