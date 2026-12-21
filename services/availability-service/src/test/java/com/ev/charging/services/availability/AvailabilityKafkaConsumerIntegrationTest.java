package com.ev.charging.services.availability;

import com.ev.charging.services.availability.dto.ChargerAvailabilityDto;
import com.ev.charging.services.availability.kafka.AvailabilityEventConsumer;
import com.ev.charging.services.availability.model.ChargerAvailabilityStatus;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "spring.kafka.listener.auto-startup=true"
})
class AvailabilityKafkaConsumerIntegrationTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void containerProps(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private AvailabilityEventConsumer consumer;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void consumesDomainEventsIdempotentlyAndRoutesMalformedPayloadsToDlq() throws Exception {
        EventEnvelope confirmed = EventEnvelope.of(
                KafkaTopics.RESERVATION_CONFIRMED,
                "trace-avail-1",
                "reservation-service",
                Map.of("reservationId", 101L, "chargerId", "7701", "status", "CONFIRMED"));
        confirmed.setEventId("avail-evt-1");
        String json = objectMapper.writeValueAsString(confirmed);

        // Send duplicate deliveries of exact same eventId
        int beforeCount = consumer.getProcessedCount();
        kafkaTemplate.send(KafkaTopics.RESERVATION_CONFIRMED, "101", json).get();
        kafkaTemplate.send(KafkaTopics.RESERVATION_CONFIRMED, "101", json).get();

        long deadline = System.currentTimeMillis() + 10_000L;
        while (System.currentTimeMillis() < deadline && consumer.getProcessedCount() == beforeCount) {
            Thread.sleep(100L);
        }
        Thread.sleep(300L);
        assertThat(consumer.getProcessedCount()).isEqualTo(beforeCount + 1);

        ResponseEntity<ChargerAvailabilityDto> resp = restTemplate.getForEntity(
                "/availability/7701", ChargerAvailabilityDto.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().status()).isEqualTo(ChargerAvailabilityStatus.RESERVED);
        assertThat(resp.getBody().freeSlots()).isZero();

        // Cancellation restores AVAILABLE status
        EventEnvelope cancelled = EventEnvelope.of(
                KafkaTopics.RESERVATION_CANCELLED,
                "trace-avail-2",
                "reservation-service",
                Map.of("reservationId", 101L, "chargerId", "7701", "status", "CANCELLED"));
        kafkaTemplate.send(KafkaTopics.RESERVATION_CANCELLED, "101", objectMapper.writeValueAsString(cancelled)).get();

        long cancelDeadline = System.currentTimeMillis() + 10_000L;
        ChargerAvailabilityStatus currentStatus = ChargerAvailabilityStatus.RESERVED;
        while (System.currentTimeMillis() < cancelDeadline) {
            currentStatus = restTemplate.getForEntity("/availability/7701", ChargerAvailabilityDto.class)
                    .getBody().status();
            if (currentStatus == ChargerAvailabilityStatus.AVAILABLE) {
                break;
            }
            Thread.sleep(100L);
        }
        assertThat(currentStatus).isEqualTo(ChargerAvailabilityStatus.AVAILABLE);

        // Malformed message -> DLQ
        kafkaTemplate.send(KafkaTopics.CHARGER_STATUS_UPDATED, "bad-key", "{\"bad\":\"poison-avail\"}").get();
        try (KafkaConsumer<String, String> dlqConsumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "avail-dlq-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            dlqConsumer.subscribe(List.of(KafkaTopics.dlqTopic(KafkaTopics.CHARGER_STATUS_UPDATED)));
            boolean dlqHit = false;
            long dlqDeadline = System.currentTimeMillis() + 12_000L;
            while (System.currentTimeMillis() < dlqDeadline) {
                ConsumerRecords<String, String> records = dlqConsumer.poll(Duration.ofMillis(300));
                for (var rec : records) {
                    if (rec.value().contains("poison-avail")) {
                        dlqHit = true;
                        break;
                    }
                }
                if (dlqHit) {
                    break;
                }
            }
            assertThat(dlqHit).isTrue();
        }
    }
}
