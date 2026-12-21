package com.ev.charging.services.operatoradapter.kafka;

import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.ChargerStatusUpdatedEvent;
import com.ev.charging.shared.kafka.events.MeterValueEvent;
import com.ev.charging.shared.kafka.events.OperatorCommandFailedEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Normalizes and publishes charger status, live meter readings, and operator failure events
 * as versioned {@link EventEnvelope} records onto Kafka.
 */
@Slf4j
@Component
public class OperatorEventPublisher {

    public static final String EVENT_CHARGER_STATUS_CHANGED = "charger.status_changed";
    public static final String EVENT_SESSION_METER_UPDATED = "session.meter_updated";
    public static final String EVENT_OPERATOR_COMMAND_FAILED = "operator.command_failed";

    private static final int MAX_RECENT_EVENTS = 200;

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final Counter statusPublishedCounter;
    private final Counter meterPublishedCounter;
    private final Counter failurePublishedCounter;
    private final ConcurrentLinkedDeque<EventEnvelope> recentEnvelopes = new ConcurrentLinkedDeque<>();

    public OperatorEventPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.statusPublishedCounter = Counter.builder("voltgrid_operator_events_published_total")
                .tag("event", "charger_status")
                .register(meterRegistry);
        this.meterPublishedCounter = Counter.builder("voltgrid_operator_events_published_total")
                .tag("event", "meter_values")
                .register(meterRegistry);
        this.failurePublishedCounter = Counter.builder("voltgrid_operator_events_published_total")
                .tag("event", "command_failed")
                .register(meterRegistry);
    }

    public EventEnvelope publishChargerStatus(ChargerStatusSnapshot snapshot, String traceId) {
        ChargerStatusUpdatedEvent payload = new ChargerStatusUpdatedEvent(
                snapshot.chargerId(),
                snapshot.stationId(),
                snapshot.status().name(),
                snapshot.freeSlots(),
                snapshot.updatedAt() != null ? snapshot.updatedAt() : Instant.now());
        EventEnvelope envelope = buildEnvelope(EVENT_CHARGER_STATUS_CHANGED, traceId, payload);
        send(KafkaTopics.CHARGER_STATUS_UPDATED, snapshot.chargerId(), envelope);
        statusPublishedCounter.increment();
        return envelope;
    }

    public EventEnvelope publishMeterReading(MeterReadingSnapshot reading, String traceId) {
        MeterValueEvent payload = new MeterValueEvent(
                reading.sessionId(),
                reading.chargerId(),
                reading.operatorCode(),
                reading.powerKw(),
                reading.energyKwh(),
                reading.voltageV(),
                reading.currentA(),
                reading.socPercent(),
                reading.recordedAt() != null ? reading.recordedAt() : Instant.now());
        EventEnvelope envelope = buildEnvelope(EVENT_SESSION_METER_UPDATED, traceId, payload);
        send(KafkaTopics.METER_VALUES, String.valueOf(reading.sessionId()), envelope);
        meterPublishedCounter.increment();
        return envelope;
    }

    public EventEnvelope publishCommandFailed(
            String operatorCode,
            String chargerId,
            Long sessionId,
            String command,
            String reason,
            String traceId) {
        OperatorCommandFailedEvent payload = new OperatorCommandFailedEvent(
                operatorCode,
                chargerId,
                sessionId,
                command,
                reason,
                Instant.now());
        EventEnvelope envelope = buildEnvelope(EVENT_OPERATOR_COMMAND_FAILED, traceId, payload);
        send(KafkaTopics.OPERATOR_COMMAND_FAILED, operatorCode, envelope);
        failurePublishedCounter.increment();
        return envelope;
    }

    public List<EventEnvelope> recentEvents() {
        return List.copyOf(recentEnvelopes);
    }

    private EventEnvelope buildEnvelope(String eventType, String traceId, Object payload) {
        String effectiveTrace = (traceId == null || traceId.isBlank()) ? UUID.randomUUID().toString() : traceId;
        EventEnvelope envelope = EventEnvelope.of(eventType, effectiveTrace, "operator-adapter-service", payload);
        recentEnvelopes.addFirst(envelope);
        while (recentEnvelopes.size() > MAX_RECENT_EVENTS) {
            recentEnvelopes.pollLast();
        }
        return envelope;
    }

    private void send(String topic, String key, EventEnvelope envelope) {
        try {
            String json = objectMapper.writeValueAsString(envelope);
            kafkaTemplate.send(topic, key, json)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.debug("Kafka async send failed for topic={} key={}: {}",
                                    topic, key, ex.getMessage());
                        }
                    });
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize EventEnvelope for topic " + topic, ex);
        } catch (Exception ex) {
            log.debug("Kafka template send skipped/failed for topic={} key={}: {}",
                    topic, key, ex.getMessage());
        }
    }
}
