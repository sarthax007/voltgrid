package com.ev.charging.services.session.model;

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

@Entity
@Table(name = "sessions", schema = "session_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Session {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reservation_id", nullable = false)
    private Long reservationId;

    @Column(name = "charger_id", nullable = false)
    private Long chargerId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "idempotency_key")
    private String idempotencyKey;

    @Column(name = "operator_code")
    private String operatorCode;

    @Column(name = "external_session_ref")
    private String externalSessionRef;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "ended_at")
    private Instant endedAt;

    @Column(name = "quoted_price_per_kwh", nullable = false, precision = 10, scale = 4)
    private BigDecimal quotedPricePerKwh = new BigDecimal("18.0000");

    @Column(name = "energy_kwh", nullable = false, precision = 10, scale = 4)
    private BigDecimal energyKwh = BigDecimal.ZERO;

    @Column(name = "current_power_kw", nullable = false, precision = 10, scale = 3)
    private BigDecimal currentPowerKw = BigDecimal.ZERO;

    @Column(name = "peak_power_kw", nullable = false, precision = 10, scale = 3)
    private BigDecimal peakPowerKw = BigDecimal.ZERO;

    @Column(name = "avg_power_kw", nullable = false, precision = 10, scale = 3)
    private BigDecimal avgPowerKw = BigDecimal.ZERO;

    @Column(name = "soc_percent", nullable = false)
    private Integer socPercent = 0;

    @Column(name = "cost_so_far", nullable = false, precision = 12, scale = 4)
    private BigDecimal costSoFar = BigDecimal.ZERO;

    @Column(name = "last_seq_no", nullable = false)
    private Long lastSeqNo = 0L;

    @Column(name = "last_meter_at")
    private Instant lastMeterAt;

    @Column(name = "reading_count", nullable = false)
    private Long readingCount = 0L;

    @Column(name = "failure_reason")
    private String failureReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private SessionStatus status = SessionStatus.STARTING;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt;

    public enum SessionStatus {
        STARTING,
        CHARGING,
        STOPPING,
        COMPLETED,
        FAILED
    }
}
