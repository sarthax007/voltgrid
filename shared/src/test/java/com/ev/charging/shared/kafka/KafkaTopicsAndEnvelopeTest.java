package com.ev.charging.shared.kafka;

import com.ev.charging.shared.model.EventEnvelope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaTopicsAndEnvelopeTest {

    @Test
    void everyCatalogTopicDefinesDlqAndEnvelopeCarriesVersionAndTraceId() {
        assertThat(KafkaTopics.catalog()).isNotEmpty();
        assertThat(KafkaTopics.allTopicsWithDlq())
                .hasSize(KafkaTopics.catalog().size() * 2);
        assertThat(KafkaTopics.dlqTopic(KafkaTopics.STATION_UPDATED)).isEqualTo("station.updated.dlq");
        assertThat(KafkaTopics.dlqTopic(KafkaTopics.RESERVATION_CONFIRMED)).isEqualTo("reservation.confirmed.dlq");

        EventEnvelope envelope = EventEnvelope.of(
                KafkaTopics.STATION_UPDATED, "trace-xyz", "station-service", "payload");
        assertThat(envelope.getEventId()).isNotBlank();
        assertThat(envelope.getVersion()).isEqualTo("1.0");
        assertThat(envelope.getTraceId()).isEqualTo("trace-xyz");
        assertThat(envelope.getEventType()).isEqualTo(KafkaTopics.STATION_UPDATED);
    }
}
