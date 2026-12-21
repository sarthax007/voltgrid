package com.ev.charging.services.reservation;

import com.ev.charging.services.repository.ReservationOutboxEventRepository;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import com.ev.charging.services.reservation.kafka.ReservationOutboxRelay;
import com.ev.charging.services.reservation.kafka.ReservationPaymentEventConsumer;
import com.ev.charging.services.reservation.service.ReservationCoreService;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.OutboxRelaySupport.RelayBatchOutcome;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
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
        "voltgrid.kafka.outbox.enabled=true",
        "voltgrid.kafka.outbox.initial-delay-ms=600000",
        "voltgrid.kafka.outbox.poll-ms=600000",
        "voltgrid.kafka.outbox.send-timeout-ms=5000",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "spring.kafka.listener.auto-startup=true",
        "reservation.scheduler.enabled=false"
})
class ReservationOutboxRelayIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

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
    private ReservationCoreService coreService;

    @Autowired
    private ReservationOutboxRelay outboxRelay;

    @Autowired
    private ReservationOutboxEventRepository outboxEventRepository;

    @Autowired
    private ReservationPaymentEventConsumer paymentEventConsumer;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void relaysReservationEventsToKafkaAndDeduplicatesConsumedPaymentEvents() throws Exception {
        LocalDateTime start = LocalDateTime.now().plusHours(2).withNano(0);
        ReservationResponse created = coreService.createReservation(
                "idem-k-res-1",
                new CreateReservationRequest(7777L, "driver-k", start, start.plusMinutes(30),
                        new BigDecimal("100.00"), new BigDecimal("18.0000")),
                "trace-res-k-1").body();

        RelayBatchOutcome outcome = outboxRelay.relayOnce();
        assertThat(outcome.published()).isEqualTo(1);
        assertThat(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING")).isEmpty();
        assertThat(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PUBLISHED")).hasSize(1);

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "res-verifier-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(KafkaTopics.RESERVATION_CREATED));
            String receivedValue = null;
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline && receivedValue == null) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
                for (var rec : records) {
                    if (rec.key().equals(created.reservationId().toString())) {
                        receivedValue = rec.value();
                        break;
                    }
                }
            }
            assertThat(receivedValue).isNotNull();
            EventEnvelope env = objectMapper.readValue(receivedValue, EventEnvelope.class);
            assertThat(env.getVersion()).isEqualTo("1.0");
            assertThat(env.getTraceId()).isEqualTo("trace-res-k-1");
        }

        // Duplicate payment.authorized message is processed exactly once
        int before = paymentEventConsumer.getProcessedCount();
        EventEnvelope payEvt = EventEnvelope.of(
                KafkaTopics.PAYMENT_AUTHORIZED,
                "trace-pay-dup",
                "payment-service",
                Map.of("paymentId", 900L, "status", "AUTHORIZED"));
        payEvt.setEventId("pay-dup-id-1");
        String payJson = objectMapper.writeValueAsString(payEvt);
        kafkaTemplate.send(KafkaTopics.PAYMENT_AUTHORIZED, "900", payJson).get();
        kafkaTemplate.send(KafkaTopics.PAYMENT_AUTHORIZED, "900", payJson).get();

        long dedupDeadline = System.currentTimeMillis() + 8_000L;
        while (System.currentTimeMillis() < dedupDeadline && paymentEventConsumer.getProcessedCount() == before) {
            Thread.sleep(100L);
        }
        Thread.sleep(300L);
        assertThat(paymentEventConsumer.getProcessedCount()).isEqualTo(before + 1);
    }
}
