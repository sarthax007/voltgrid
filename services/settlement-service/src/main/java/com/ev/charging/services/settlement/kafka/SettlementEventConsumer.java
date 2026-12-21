package com.ev.charging.services.settlement.kafka;

import com.ev.charging.services.settlement.model.SettledSession;
import com.ev.charging.services.settlement.repository.SettledSessionRepository;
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
import java.math.RoundingMode;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@RequiredArgsConstructor
public class SettlementEventConsumer {

    private final SettledSessionRepository settledSessionRepository;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicInteger settledConsumedCount = new AtomicInteger();

    @Value("${spring.kafka.consumer.group-id:settlement-service}")
    private String consumerGroup;

    @KafkaListener(
            topics = KafkaTopics.BILLING_SETTLED,
            groupId = "${spring.kafka.consumer.group-id:settlement-service}")
    public void onBillingSettled(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || !payload.hasNonNull("sessionId") || !payload.hasNonNull("operatorId")) {
            throw new InvalidEventEnvelopeException("billing.settled missing sessionId/operatorId");
        }

        if (!ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate, "settlement_schema", envelope.getEventId(), consumerGroup, record.topic())) {
            return;
        }

        long sessionId = payload.get("sessionId").asLong();
        if (!settledSessionRepository.existsById(sessionId)) {
            SettledSession s = new SettledSession();
            s.setSessionId(sessionId);
            s.setInvoiceId(payload.hasNonNull("invoiceId") ? payload.get("invoiceId").asLong() : null);
            s.setOperatorId(payload.get("operatorId").asLong());
            s.setUserId(payload.path("userId").asText("driver-unknown"));
            s.setPaymentId(payload.hasNonNull("paymentId") ? payload.get("paymentId").asLong() : null);
            s.setCapturedAmount(payload.path("capturedAmount").decimalValue().setScale(2, RoundingMode.HALF_UP));
            s.setPlatformFeeAmount(
                    payload.path("platformFeeAmount").decimalValue().setScale(2, RoundingMode.HALF_UP));
            s.setOperatorNetAmount(
                    payload.path("operatorNetAmount").decimalValue().setScale(2, RoundingMode.HALF_UP));
            s.setCurrency(payload.path("currency").asText("INR"));
            Instant settledAt = payload.hasNonNull("settledAt")
                    ? Instant.parse(payload.get("settledAt").asText())
                    : Instant.now();
            s.setSettledAt(settledAt);
            if (s.getOperatorNetAmount().compareTo(BigDecimal.ZERO) > 0) {
                settledSessionRepository.save(s);
            }
        }
        settledConsumedCount.incrementAndGet();
    }

    public int getSettledConsumedCount() {
        return settledConsumedCount.get();
    }
}
