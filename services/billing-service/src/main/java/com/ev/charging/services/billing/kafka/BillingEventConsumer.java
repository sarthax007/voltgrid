package com.ev.charging.services.billing.kafka;

import com.ev.charging.services.billing.dto.CalculateInvoiceRequest;
import com.ev.charging.services.billing.service.BillingInvoiceService;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaConsumerSupport.InvalidEventEnvelopeException;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@RequiredArgsConstructor
public class BillingEventConsumer {

    private final BillingInvoiceService invoiceService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicInteger processedCount = new AtomicInteger();

    @Value("${spring.kafka.consumer.group-id:billing-service}")
    private String consumerGroup;

    @KafkaListener(
            topics = KafkaTopics.SESSION_COMPLETED,
            groupId = "${spring.kafka.consumer.group-id:billing-service}")
    public void onSessionCompleted(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || !payload.hasNonNull("sessionId") || !payload.hasNonNull("userId")) {
            throw new InvalidEventEnvelopeException("session.completed event missing sessionId/userId");
        }

        if (!ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate, "billing_schema", envelope.getEventId(), consumerGroup, record.topic())) {
            return;
        }

        Long sessionId = payload.get("sessionId").asLong();
        Long reservationId = payload.hasNonNull("reservationId") ? payload.get("reservationId").asLong() : 0L;
        String userId = payload.get("userId").asText();
        BigDecimal energyKwh = payload.hasNonNull("energyKwh")
                ? payload.get("energyKwh").decimalValue()
                : BigDecimal.ZERO;

        invoiceService.calculateOrGetInvoice(
                new CalculateInvoiceRequest(
                        sessionId,
                        reservationId,
                        userId,
                        null,
                        null,
                        energyKwh,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                envelope.getTraceId());
        processedCount.incrementAndGet();
    }

    public int getProcessedCount() {
        return processedCount.get();
    }
}
