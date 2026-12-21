package com.ev.charging.services.payment;

import com.ev.charging.services.payment.dto.PreAuthRequest;
import com.ev.charging.services.payment.kafka.PaymentOutboxRelay;
import com.ev.charging.services.payment.service.PaymentLifecycleService;
import com.ev.charging.services.repository.OutboxEventRepository;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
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
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.outbox.enabled=true",
        "voltgrid.kafka.outbox.initial-delay-ms=600000",
        "voltgrid.kafka.outbox.poll-ms=600000",
        "voltgrid.kafka.outbox.send-timeout-ms=5000",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "payment.gateway.mode=success"
})
class PaymentOutboxRelayIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void kafkaProps(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired
    private PaymentLifecycleService lifecycleService;

    @Autowired
    private PaymentOutboxRelay outboxRelay;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void relaysPaymentAuthorizedOutboxEventWithVersionAndTraceId() throws Exception {
        var result = lifecycleService.preAuthorize(
                "idem-k-pay-1",
                new PreAuthRequest(888L, "driver-k-pay", new BigDecimal("250.00"), "INR", "tok_k"),
                "trace-pay-k-1");
        assertThat(result.body().paymentId()).isNotNull();

        RelayBatchOutcome outcome = outboxRelay.relayOnce();
        assertThat(outcome.published()).isEqualTo(1);
        assertThat(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING")).isEmpty();
        assertThat(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PUBLISHED")).hasSize(1);

        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "pay-verifier-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(KafkaTopics.PAYMENT_AUTHORIZED));
            String receivedValue = null;
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline && receivedValue == null) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
                for (var rec : records) {
                    if (rec.key().equals(result.body().paymentId().toString())) {
                        receivedValue = rec.value();
                        break;
                    }
                }
            }
            assertThat(receivedValue).isNotNull();
            EventEnvelope env = objectMapper.readValue(receivedValue, EventEnvelope.class);
            assertThat(env.getVersion()).isEqualTo("1.0");
            assertThat(env.getTraceId()).isEqualTo("trace-pay-k-1");
        }
    }
}
