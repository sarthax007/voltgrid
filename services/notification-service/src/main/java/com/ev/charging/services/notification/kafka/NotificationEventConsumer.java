package com.ev.charging.services.notification.kafka;

import com.ev.charging.services.notification.service.NotificationDispatchService;
import com.ev.charging.services.notification.service.NotificationTemplateService;
import com.ev.charging.services.notification.service.NotificationTemplateService.RenderedNotification;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Idempotent Kafka consumer subscribing to booking, session, billing, payment, and settlement
 * lifecycle events, deduplicating via {@code notification_schema.processed_events} and routing
 * malformed envelopes/payloads to {@code *.dlq}.
 */
@Slf4j
@Component
public class NotificationEventConsumer {

    private final NotificationTemplateService templateService;
    private final NotificationDispatchService dispatchService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Counter deduplicatedCounter;
    private final AtomicInteger processedEventsCount = new AtomicInteger(0);
    private final AtomicInteger deduplicatedEventsCount = new AtomicInteger(0);

    @Value("${spring.kafka.consumer.group-id:notification-service}")
    private String consumerGroup;

    public NotificationEventConsumer(
            NotificationTemplateService templateService,
            NotificationDispatchService dispatchService,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.templateService = templateService;
        this.dispatchService = dispatchService;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.deduplicatedCounter = Counter.builder("voltgrid_notification_deduplicated_total")
                .register(meterRegistry);
    }

    @KafkaListener(
            topics = {
                    KafkaTopics.RESERVATION_CONFIRMED,
                    KafkaTopics.RESERVATION_CANCELLED,
                    KafkaTopics.SESSION_STARTED,
                    KafkaTopics.SESSION_COMPLETED,
                    KafkaTopics.BILLING_INVOICE_GENERATED,
                    KafkaTopics.PAYMENT_FAILED,
                    KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED
            },
            groupId = "${spring.kafka.consumer.group-id:notification-service}")
    public void onDomainEvent(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        // Validate payload schema before marking processed so malformed events route to *.dlq
        RenderedNotification rendered = templateService.render(record.topic(), envelope);

        if (!ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate, "notification_schema", envelope.getEventId(), consumerGroup, record.topic())) {
            deduplicatedCounter.increment();
            deduplicatedEventsCount.incrementAndGet();
            log.debug("Deduplicated notification event id={} topic={}", envelope.getEventId(), record.topic());
            return;
        }

        dispatchService.dispatchRendered(
                rendered, envelope.getEventId(), envelope.getTraceId(), record.topic());
        processedEventsCount.incrementAndGet();
    }

    public int getProcessedEventsCount() {
        return processedEventsCount.get();
    }

    public int getDeduplicatedEventsCount() {
        return deduplicatedEventsCount.get();
    }
}
