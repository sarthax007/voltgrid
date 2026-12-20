package com.ev.charging.services.session;

import com.ev.charging.services.session.model.MeterReading;
import com.ev.charging.services.session.model.Session;
import com.ev.charging.services.session.model.SessionOutboxEvent;
import com.ev.charging.services.session.repository.MeterReadingRepository;
import com.ev.charging.services.session.repository.SessionOutboxEventRepository;
import com.ev.charging.services.session.repository.SessionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
class SessionPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private MeterReadingRepository meterReadingRepository;

    @Autowired
    private SessionOutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsSessionDailyPartitionedMeterReadingAndEnforcesOptimisticLocking() {
        Session session = new Session();
        session.setReservationId(501L);
        session.setChargerId(101L);
        session.setUserId("user-1");
        session.setStartedAt(Instant.now());
        session.setStatus(Session.SessionStatus.STARTING);
        Session savedSession = sessionRepository.save(session);

        assertThat(savedSession.getId()).isNotNull();
        assertThat(savedSession.getVersion()).isEqualTo(0L);

        MeterReading reading = new MeterReading();
        reading.setSessionId(savedSession.getId());
        reading.setTs(LocalDateTime.of(2026, 12, 20, 15, 30, 0));
        reading.setKwh(new BigDecimal("12.3450"));
        reading.setPowerKw(new BigDecimal("44.500"));
        reading.setSeqNo(1L);
        MeterReading savedReading = meterReadingRepository.save(reading);

        assertThat(savedReading.getId()).isNotNull();
        assertThat(meterReadingRepository.findBySessionIdOrderByTsAsc(savedSession.getId())).hasSize(1);

        Integer partitionRowCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM session_schema.meter_readings_2026_12_20 WHERE session_id = ?",
                Integer.class,
                savedSession.getId());
        assertThat(partitionRowCount).isEqualTo(1);

        SessionOutboxEvent outbox = new SessionOutboxEvent();
        outbox.setAggregateId(savedSession.getId().toString());
        outbox.setTraceId("trace-sess-1");
        outbox.setTopic("session.started");
        outbox.setPayload("{\"sessionId\":" + savedSession.getId() + "}");
        assertThat(outboxEventRepository.save(outbox).getId()).isNotNull();

        Session copyA = sessionRepository.findById(savedSession.getId()).orElseThrow();
        Session copyB = sessionRepository.findById(savedSession.getId()).orElseThrow();

        copyA.setStatus(Session.SessionStatus.CHARGING);
        Session updatedA = sessionRepository.saveAndFlush(copyA);
        assertThat(updatedA.getVersion()).isEqualTo(1L);

        copyB.setStatus(Session.SessionStatus.COMPLETED);
        assertThatThrownBy(() -> sessionRepository.saveAndFlush(copyB))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("session_schema");
    }
}
