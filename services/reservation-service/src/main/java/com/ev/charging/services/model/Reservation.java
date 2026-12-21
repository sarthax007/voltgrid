package com.ev.charging.services.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;

@Entity
@Table(name = "reservations", schema = "reservation_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Reservation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", unique = true, nullable = false)
    private String idempotencyKey;

    @Column(name = "charger_id", nullable = false)
    private Long chargerId; // Reference to the charger/station slot

    @Column(name = "user_id", nullable = false)
    private String userId; // User who made the reservation

    @Column(name = "start_time", nullable = false)
    private LocalDateTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalDateTime endTime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReservationStatus status;

    @Column(name = "deposit_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal depositAmount = BigDecimal.ZERO;

    @Column(name = "quoted_price_per_kwh", precision = 10, scale = 4)
    private BigDecimal quotedPricePerKwh;

    @Column(name = "station_id")
    private Long stationId;

    @Column(name = "payment_id")
    private Long paymentId;

    @Column(name = "payment_status", length = 30)
    private String paymentStatus;

    @Column(name = "refunded_amount", nullable = false, precision = 10, scale = 2)
    private BigDecimal refundedAmount = BigDecimal.ZERO;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Version
    @Column(nullable = false)
    private Long version;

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