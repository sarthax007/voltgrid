package com.ev.charging.services.reservation;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.ReservationOutboxEvent;
import com.ev.charging.services.repository.ReservationOutboxEventRepository;
import com.ev.charging.services.repository.ReservationRepository;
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
class ReservationPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationOutboxEventRepository outboxEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsReservationAndOutboxAndEnforcesOptimisticLocking() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 20, 14, 0);
        Reservation reservation = Reservation.of("idem-res-1", 101L, "user-1", start, start.plusMinutes(30));
        reservation.setDepositAmount(new BigDecimal("100.00"));
        reservation.setQuotedPricePerKwh(new BigDecimal("18.5000"));
        Reservation saved = reservationRepository.save(reservation);

        assertThat(saved.getId()).isNotNull();
        assertThat(saved.getVersion()).isEqualTo(0L);

        ReservationOutboxEvent outbox = new ReservationOutboxEvent();
        outbox.setAggregateId(saved.getId().toString());
        outbox.setTraceId("trace-res-1");
        outbox.setTopic("reservation.created");
        outbox.setPayload("{\"reservationId\":" + saved.getId() + "}");
        ReservationOutboxEvent savedOutbox = outboxEventRepository.save(outbox);
        assertThat(savedOutbox.getId()).isNotNull();

        Reservation copyA = reservationRepository.findById(saved.getId()).orElseThrow();
        Reservation copyB = reservationRepository.findById(saved.getId()).orElseThrow();

        copyA.setStatus(Reservation.ReservationStatus.CONFIRMED);
        Reservation updatedA = reservationRepository.saveAndFlush(copyA);
        assertThat(updatedA.getVersion()).isEqualTo(1L);

        copyB.setStatus(Reservation.ReservationStatus.EXPIRED);
        assertThatThrownBy(() -> reservationRepository.saveAndFlush(copyB))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("reservation_schema");
    }
}
