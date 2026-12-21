package com.ev.charging.shared.model;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/**
 * Versioned event envelope shared across all services and Kafka producers.
 * Contains event ID, trace ID for distributed tracing, and version for schema evolution.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EventEnvelope {
    private String eventId = UUID.randomUUID().toString();
    private String eventType;
    private String traceId;
    private String version = "1.0";
    private String source;
    private Instant timestamp = Instant.now();
    private Object payload;

    public EventEnvelope(String traceId, String version, String source, Instant timestamp, Object payload) {
        this.eventId = UUID.randomUUID().toString();
        this.traceId = traceId;
        this.version = (version == null || version.isBlank()) ? "1.0" : version;
        this.source = source;
        this.timestamp = timestamp != null ? timestamp : Instant.now();
        this.payload = payload;
    }

    public static EventEnvelope of(String eventType, String traceId, String source, Object payload) {
        EventEnvelope envelope = new EventEnvelope(traceId, "1.0", source, Instant.now(), payload);
        envelope.setEventType(eventType);
        return envelope;
    }
}
