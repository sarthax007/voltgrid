package com.ev.charging.shared.model;

import lombok.Data;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;

/**
 * Versioned event envelope shared across all services and Kafka producers.
 * Contains trace ID for distributed tracing and version for schema evolution.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EventEnvelope {
    private String traceId;
    private String version = "1.0";
    private String source;
    private java.time.Instant timestamp = java.time.Instant.now();
    private Object payload;
}