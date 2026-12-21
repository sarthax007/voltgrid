package com.ev.charging.services.availability.kafka;

import com.ev.charging.services.availability.dto.ChargerStatusUpdateRequest;
import com.ev.charging.services.availability.model.ChargerAvailabilityStatus;
import com.ev.charging.services.availability.service.AvailabilityService;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Idempotently consumes charger and reservation lifecycle events to keep Redis live availability updated,
 * routing malformed or unrecoverable poison messages to {@code *.dlq}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AvailabilityEventConsumer {

    private static final String PROCESSED_KEY_PREFIX = "voltgrid:availability:processed:";
    private static final Duration DEDUP_TTL = Duration.ofHours(24);

    private final AvailabilityService availabilityService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    private final Set<String> localProcessedFallback = ConcurrentHashMap.newKeySet();
    private final AtomicInteger processedCount = new AtomicInteger();

    @KafkaListener(
            topics = {
                    KafkaTopics.CHARGER_STATUS_UPDATED,
                    KafkaTopics.RESERVATION_CONFIRMED,
                    KafkaTopics.RESERVATION_CANCELLED,
                    KafkaTopics.RESERVATION_EXPIRED,
                    KafkaTopics.RESERVATION_NO_SHOW
            },
            groupId = "${spring.kafka.consumer.group-id:availability-service}")
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        if (!markProcessedOnce(envelope.getEventId())) {
            return;
        }

        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || !payload.hasNonNull("chargerId")) {
            throw new KafkaConsumerSupport.InvalidEventEnvelopeException(
                    "Missing chargerId in availability event payload");
        }

        String chargerId = payload.get("chargerId").asText();
        switch (record.topic()) {
            case KafkaTopics.CHARGER_STATUS_UPDATED -> {
                String rawStatus = payload.path("status").asText("UNKNOWN").toUpperCase(Locale.ROOT);
                ChargerAvailabilityStatus status = ChargerAvailabilityStatus.valueOf(rawStatus);
                Integer freeSlots = payload.has("freeSlots") ? payload.get("freeSlots").asInt() : null;
                availabilityService.updateStatus(new ChargerStatusUpdateRequest(chargerId, status, freeSlots, null));
            }
            case KafkaTopics.RESERVATION_CONFIRMED ->
                availabilityService.updateStatus(
                        new ChargerStatusUpdateRequest(chargerId, ChargerAvailabilityStatus.RESERVED, 0, null));
            case KafkaTopics.RESERVATION_CANCELLED,
                 KafkaTopics.RESERVATION_EXPIRED,
                 KafkaTopics.RESERVATION_NO_SHOW ->
                availabilityService.updateStatus(
                        new ChargerStatusUpdateRequest(chargerId, ChargerAvailabilityStatus.AVAILABLE, 1, null));
            default -> log.debug("Ignoring unhandled topic={}", record.topic());
        }
        processedCount.incrementAndGet();
    }

    public int getProcessedCount() {
        return processedCount.get();
    }

    private boolean markProcessedOnce(String eventId) {
        try {
            Boolean inserted = redisTemplate.opsForValue().setIfAbsent(
                    PROCESSED_KEY_PREFIX + eventId, "1", DEDUP_TTL);
            return Boolean.TRUE.equals(inserted);
        } catch (Exception ex) {
            return localProcessedFallback.add(eventId);
        }
    }
}
