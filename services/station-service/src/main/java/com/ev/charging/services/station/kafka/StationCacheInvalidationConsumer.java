package com.ev.charging.services.station.kafka;

import com.ev.charging.services.station.cache.TwoTierCacheService;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.kafka.events.StationUpdatedEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Consumes {@code station.updated} under a per-instance group ID so every replica clears
 * stale Caffeine L1 cache entries while deduplicating redeliveries via {@code processed_events}.
 */
@Component
@RequiredArgsConstructor
public class StationCacheInvalidationConsumer {

    private final TwoTierCacheService twoTierCacheService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final String stationCacheInvalidatorGroupId;

    private final AtomicInteger invalidationsApplied = new AtomicInteger();

    @KafkaListener(
            topics = KafkaTopics.STATION_UPDATED,
            groupId = "#{@stationCacheInvalidatorGroupId}")
    public void onStationUpdated(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        boolean firstTime = ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate,
                "station_schema",
                envelope.getEventId(),
                stationCacheInvalidatorGroupId,
                record.topic());
        if (!firstTime) {
            return;
        }

        StationUpdatedEvent payload = objectMapper.convertValue(envelope.getPayload(), StationUpdatedEvent.class);
        Long stationId = payload != null ? payload.stationId() : null;
        Long operatorId = payload != null ? payload.operatorId() : null;
        twoTierCacheService.evictLocalL1FromEvent(stationId, operatorId);
        invalidationsApplied.incrementAndGet();
    }

    public int getInvalidationsApplied() {
        return invalidationsApplied.get();
    }
}
