package com.ev.charging.services.model;

import com.ev.charging.shared.model.EventEnvelope;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import java.util.UUID;
import java.time.Instant;

@Entity
@Table(name = "outbox_events")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OutboxEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    @Column(nullable = false, unique = true)
    private String traceId;

    @Column(nullable = false)
    private String type; // e.g., "payment.processed", "station.updated"

    @Column(name = "payload", columnDefinition = "JSON")
    private String payload; // JSON serialized event

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "status", nullable = false)
    private String status = "PENDING"; // PENDING, SENT, FAILED
}