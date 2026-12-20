package com.ev.charging.services.settlement;

import com.ev.charging.services.settlement.model.Payout;
import com.ev.charging.services.settlement.model.SettlementOutboxEvent;
import com.ev.charging.services.settlement.repository.PayoutRepository;
import com.ev.charging.services.settlement.repository.SettlementOutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
class SettlementPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private PayoutRepository payoutRepository;

    @Autowired
    private SettlementOutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsPayoutAndOutboxInSettlementSchema() {
        Instant now = Instant.now();
        Payout payout = new Payout();
        payout.setOperatorId(42L);
        payout.setPeriodStart(now.minus(1, ChronoUnit.DAYS));
        payout.setPeriodEnd(now);
        payout.setAmount(new BigDecimal("12500.50"));
        payout.setIdempotencyKey("settle-op42-2026-12-20");
        Payout saved = payoutRepository.save(payout);

        assertThat(saved.getId()).isNotNull();
        assertThat(payoutRepository.findByIdempotencyKey("settle-op42-2026-12-20")).isPresent();

        SettlementOutboxEvent outbox = new SettlementOutboxEvent();
        outbox.setAggregateId(saved.getId().toString());
        outbox.setTraceId("trace-settle-1");
        outbox.setTopic("settlement.ready");
        outbox.setPayload("{\"payoutId\":" + saved.getId() + "}");
        assertThat(outboxEventRepository.save(outbox).getId()).isNotNull();

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("settlement_schema");
    }
}
