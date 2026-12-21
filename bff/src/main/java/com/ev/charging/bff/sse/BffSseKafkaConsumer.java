package com.ev.charging.bff.sse;

import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Consumes real-time charger status and charging session telemetry events from Kafka
 * and fans them out to connected browser/mobile SSE subscribers via {@link SseSubscriptionHub}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BffSseKafkaConsumer {

    private final SseSubscriptionHub hub;
    private final ObjectMapper objectMapper;
    private final AtomicInteger streamedEventsCount = new AtomicInteger(0);

    @KafkaListener(
            topics = {
                    KafkaTopics.CHARGER_STATUS_UPDATED,
                    KafkaTopics.METER_VALUES,
                    KafkaTopics.SESSION_STARTED,
                    KafkaTopics.SESSION_COMPLETED
            },
            groupId = "${spring.kafka.consumer.group-id:bff-sse}")
    public void onStreamEvent(ConsumerRecord<String, String> record) {
        if (record.value() == null || record.value().isBlank()) {
            return;
        }
        JsonNode payload;
        try {
            JsonNode root = objectMapper.readTree(record.value());
            if (root.has("payload") && root.has("version")) {
                EventEnvelope env = objectMapper.treeToValue(root, EventEnvelope.class);
                payload = objectMapper.valueToTree(env.getPayload());
            } else {
                payload = root;
            }
        } catch (Exception ex) {
            log.warn("Ignoring unparseable SSE Kafka message topic={}: {}", record.topic(), ex.getMessage());
            return;
        }

        if (payload == null || payload.isNull() || payload.isMissingNode()) {
            return;
        }

        switch (record.topic()) {
            case KafkaTopics.CHARGER_STATUS_UPDATED -> handleChargerStatus(payload);
            case KafkaTopics.METER_VALUES -> handleMeterValue(payload);
            case KafkaTopics.SESSION_STARTED -> handleSessionLifecycle(payload, "session.started", false);
            case KafkaTopics.SESSION_COMPLETED -> handleSessionLifecycle(payload, "session.completed", true);
            default -> log.debug("Unhandled topic {}", record.topic());
        }
        streamedEventsCount.incrementAndGet();
    }

    public int getStreamedEventsCount() {
        return streamedEventsCount.get();
    }

    private void handleChargerStatus(JsonNode payload) {
        if (!payload.hasNonNull("stationId")) {
            return;
        }
        Long stationId = payload.get("stationId").asLong();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("stationId", stationId);
        data.put("chargerId", payload.path("chargerId").asText(""));
        data.put("status", payload.path("status").asText("UNKNOWN"));
        data.put("freeSlots", payload.path("freeSlots").asInt(0));
        data.put("updatedAt", payload.path("updatedAt").asText(""));
        hub.broadcastStationEvent(stationId, "charger.status.updated", data);
    }

    private void handleMeterValue(JsonNode payload) {
        if (!payload.hasNonNull("sessionId")) {
            return;
        }
        Long sessionId = payload.get("sessionId").asLong();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        data.put("chargerId", payload.path("chargerId").asText(""));
        data.put("powerKw", payload.path("powerKw").asDouble(0.0));
        data.put("energyKwh", payload.path("energyKwh").asDouble(0.0));
        data.put("socPercent", payload.path("socPercent").asInt(0));
        if (payload.hasNonNull("costSoFar")) {
            data.put("costSoFar", payload.get("costSoFar").decimalValue());
        }
        data.put("recordedAt", payload.path("recordedAt").asText(""));
        hub.broadcastSessionEvent(sessionId, "session.meter_updated", data, false);
    }

    private void handleSessionLifecycle(JsonNode payload, String eventName, boolean terminal) {
        if (!payload.hasNonNull("sessionId")) {
            return;
        }
        Long sessionId = payload.get("sessionId").asLong();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sessionId", sessionId);
        data.put("reservationId", payload.hasNonNull("reservationId") ? payload.get("reservationId").asLong() : null);
        data.put("chargerId", payload.hasNonNull("chargerId") ? payload.get("chargerId").asLong() : null);
        data.put("status", payload.path("status").asText(terminal ? "COMPLETED" : "ACTIVE"));
        data.put("energyKwh", payload.path("energyKwh").asDouble(0.0));
        hub.broadcastSessionEvent(sessionId, eventName, data, terminal);
    }
}
