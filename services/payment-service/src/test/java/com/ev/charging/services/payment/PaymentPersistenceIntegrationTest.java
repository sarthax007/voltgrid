package com.ev.charging.services.payment;

import com.ev.charging.services.model.OutboxEvent;
import com.ev.charging.services.model.Payment;
import com.ev.charging.services.repository.OutboxEventRepository;
import com.ev.charging.services.repository.PaymentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092"
})
class PaymentPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsPaymentAndJsonbOutboxEventInPaymentSchema() {
        Payment payment = Payment.of("idem-pay-1", 150.0, "success");
        payment.setUserId("user-1");
        payment.setReservationId(10L);
        payment.setGatewayRef("gw-ref-1");
        Payment saved = paymentRepository.save(payment);

        assertThat(saved.getId()).isNotNull();
        assertThat(paymentRepository.findByIdempotencyKey("idem-pay-1")).isPresent();

        OutboxEvent event = new OutboxEvent();
        event.setTraceId("trace-pay-1");
        event.setType("payment.captured");
        event.setPayload("{\"paymentId\":" + saved.getId() + ",\"amount\":150.0}");
        OutboxEvent savedEvent = outboxEventRepository.save(event);

        assertThat(savedEvent.getId()).isNotNull();
        assertThat(outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING")).hasSize(1);

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("payment_schema");
    }
}
