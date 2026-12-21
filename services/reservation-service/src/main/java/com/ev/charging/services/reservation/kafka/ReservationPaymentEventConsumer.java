package com.ev.charging.services.reservation.kafka;

import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Idempotent Kafka consumer for payment domain events in {@code reservation-service}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ReservationPaymentEventConsumer {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    @Value("${spring.kafka.consumer.group-id:reservation-service}")
    private String consumerGroup;

    private final AtomicInteger processedCount = new AtomicInteger();

    @KafkaListener(
            topics = {KafkaTopics.PAYMENT_AUTHORIZED, KafkaTopics.PAYMENT_FAILED},
            groupId = "${spring.kafka.consumer.group-id:reservation-service}")
    public void onPaymentEvent(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        boolean firstTime = ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate,
                "reservation_schema",
                envelope.getEventId(),
                consumerGroup,
                record.topic());
        if (!firstTime) {
            return;
        }
        processedCount.incrementAndGet();
        log.debug("Reservation service processed eventId={} topic={} traceId={}",
                envelope.getEventId(), record.topic(), envelope.getTraceId());
    }

    public int getProcessedCount() {
        return processedCount.get();
    }
}
