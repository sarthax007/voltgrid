package com.ev.charging.services.session.kafka;

import com.ev.charging.services.session.dto.IngestMeterReadingRequest;
import com.ev.charging.services.session.service.SessionLifecycleService;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaConsumerSupport.InvalidEventEnvelopeException;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Consumes live meter stream readings ({@code meter.values}) and operator charger confirmations
 * ({@code charger.status.updated}) idempotently, routing poison payloads to {@code *.dlq}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionEventConsumer {

    private final SessionLifecycleService sessionLifecycleService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicInteger meterEventsProcessed = new AtomicInteger();

    @Value("${spring.kafka.consumer.group-id:session-service}")
    private String consumerGroup;

    @KafkaListener(
            topics = KafkaTopics.METER_VALUES,
            groupId = "${spring.kafka.consumer.group-id:session-service}")
    public void onMeterValue(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        if ("session-service".equalsIgnoreCase(envelope.getSource())) {
            return;
        }

        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || !payload.hasNonNull("sessionId")) {
            throw new InvalidEventEnvelopeException("Meter event missing required sessionId");
        }

        long sessionId = payload.get("sessionId").asLong(-1L);
        if (sessionId <= 0) {
            throw new InvalidEventEnvelopeException("Meter event has invalid sessionId");
        }

        BigDecimal kwh = readDecimal(payload, "energyKwh", "kwh");
        BigDecimal powerKw = readDecimal(payload, "powerKw", "power_kw");
        if (kwh == null || powerKw == null || kwh.signum() < 0 || powerKw.signum() < 0) {
            throw new InvalidEventEnvelopeException("Meter event missing non-negative energyKwh/powerKw");
        }

        BigDecimal voltageV = readDecimal(payload, "voltageV", "voltage_v");
        BigDecimal currentA = readDecimal(payload, "currentA", "current_a");
        Integer soc = payload.hasNonNull("socPercent") ? payload.get("socPercent").asInt() : null;
        Long seqNo = payload.hasNonNull("seqNo") ? payload.get("seqNo").asLong() : null;
        Instant recordedAt = payload.hasNonNull("recordedAt")
                ? Instant.parse(payload.get("recordedAt").asText())
                : Instant.now();

        sessionLifecycleService.ingestMeterReading(
                sessionId,
                new IngestMeterReadingRequest(
                        kwh,
                        powerKw,
                        voltageV,
                        currentA,
                        soc,
                        seqNo,
                        recordedAt,
                        envelope.getEventId(),
                        envelope.getTraceId()),
                consumerGroup);
        meterEventsProcessed.incrementAndGet();
    }

    @KafkaListener(
            topics = KafkaTopics.CHARGER_STATUS_UPDATED,
            groupId = "${spring.kafka.consumer.group-id:session-service}-status")
    public void onChargerStatusUpdated(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        if (!ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate, "session_schema", envelope.getEventId(), consumerGroup, record.topic())) {
            return;
        }

        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || !payload.hasNonNull("chargerId")) {
            throw new InvalidEventEnvelopeException("Charger status event missing chargerId");
        }

        String rawStatus = payload.path("status").asText("").toUpperCase(Locale.ROOT);
        if (!"CHARGING".equals(rawStatus) && !"IN_USE".equals(rawStatus)) {
            return;
        }

        Long chargerId = parseNumericChargerId(payload.get("chargerId").asText());
        if (chargerId != null) {
            sessionLifecycleService.confirmSessionStartedByCharger(chargerId, envelope.getTraceId());
        }
    }

    public int getMeterEventsProcessed() {
        return meterEventsProcessed.get();
    }

    private static BigDecimal readDecimal(JsonNode node, String primary, String secondary) {
        if (node.hasNonNull(primary)) {
            return node.get(primary).decimalValue();
        }
        if (node.hasNonNull(secondary)) {
            return node.get(secondary).decimalValue();
        }
        return null;
    }

    private static Long parseNumericChargerId(String rawChargerId) {
        if (rawChargerId == null || rawChargerId.isBlank()) {
            return null;
        }
        String normalized = rawChargerId.trim().replaceFirst("^CHG-0*", "").replaceFirst("^CHG-", "");
        if (normalized.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(normalized);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
