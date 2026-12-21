package com.ev.charging.shared.kafka;

import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.common.TopicPartition;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Shared consumer utilities for {@link EventEnvelope} validation, exponential retry,
 * and {@code *.dlq} dead-letter routing.
 */
public final class KafkaConsumerSupport {

    private KafkaConsumerSupport() {
    }

    public static CommonErrorHandler dlqErrorHandler(
            KafkaTemplate<String, String> kafkaTemplate,
            int maxRetries,
            long initialIntervalMs,
            double multiplier,
            long maxIntervalMs) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> new TopicPartition(KafkaTopics.dlqTopic(record.topic()), record.partition()));

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(maxRetries);
        backOff.setInitialInterval(initialIntervalMs);
        backOff.setMultiplier(multiplier);
        backOff.setMaxInterval(maxIntervalMs);
        return new DefaultErrorHandler(recoverer, backOff);
    }

    public static EventEnvelope parseAndValidateEnvelope(
            ObjectMapper objectMapper,
            String rawJson,
            String fallbackEventId) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new InvalidEventEnvelopeException("Event payload is empty");
        }
        try {
            EventEnvelope envelope = objectMapper.readValue(rawJson, EventEnvelope.class);
            if (envelope.getVersion() == null || envelope.getVersion().isBlank()) {
                throw new InvalidEventEnvelopeException("EventEnvelope missing required version");
            }
            if (envelope.getTraceId() == null || envelope.getTraceId().isBlank()) {
                throw new InvalidEventEnvelopeException("EventEnvelope missing required traceId");
            }
            if (envelope.getEventId() == null || envelope.getEventId().isBlank()) {
                envelope.setEventId(fallbackEventId);
            }
            return envelope;
        } catch (InvalidEventEnvelopeException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new InvalidEventEnvelopeException("Malformed EventEnvelope JSON: " + ex.getMessage(), ex);
        }
    }

    /**
     * Raised when an incoming Kafka event fails schema/envelope validation and must be retried / sent to DLQ.
     */
    public static class InvalidEventEnvelopeException extends RuntimeException {
        public InvalidEventEnvelopeException(String message) {
            super(message);
        }

        public InvalidEventEnvelopeException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
