package com.ev.charging.services.reservation;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.model.ReservationOutboxEvent;
import com.ev.charging.services.repository.ReservationOutboxEventRepository;
import com.ev.charging.services.repository.ReservationRepository;
import com.ev.charging.services.reservation.client.AvailabilityServiceClient;
import com.ev.charging.services.reservation.client.AvailabilityServiceClient.ChargerLiveAvailability;
import com.ev.charging.services.reservation.client.PaymentServiceClient;
import com.ev.charging.services.reservation.client.PaymentServiceClient.PaymentPreAuthResult;
import com.ev.charging.services.reservation.client.PaymentServiceClient.PaymentRefundResult;
import com.ev.charging.services.reservation.client.StationServiceClient;
import com.ev.charging.services.reservation.client.StationServiceClient.StationChargerValidation;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import com.ev.charging.services.reservation.dto.TransitionReservationRequest;
import com.ev.charging.services.reservation.scheduler.ReservationExpiryAndNoShowScheduler;
import com.ev.charging.shared.model.ErrorBody;
import net.javacrumbs.shedlock.core.DefaultLockingTaskExecutor;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.provider.jdbctemplate.JdbcTemplateLockProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "reservation.orchestration.enabled=true",
        "reservation.scheduler.enabled=true",
        "reservation.scheduler.expiry-initial-delay-ms=3600000",
        "reservation.scheduler.no-show-initial-delay-ms=3600000",
        "reservation.scheduler.expiry-poll-ms=3600000",
        "reservation.scheduler.no-show-poll-ms=3600000",
        "reservation.scheduler.no-show-grace-minutes=15",
        "reservation.scheduler.lock-at-least=PT5S",
        "reservation.cancellation.cutoff-minutes=60",
        "reservation.cancellation.after-cutoff-refund-ratio=0.50"
})
class ReservationSchedulerAndCancellationIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationOutboxEventRepository outboxEventRepository;

    @Autowired
    private ReservationExpiryAndNoShowScheduler scheduler;

    @Autowired
    private DataSource dataSource;

    @MockBean
    private StationServiceClient stationServiceClient;

    @MockBean
    private AvailabilityServiceClient availabilityServiceClient;

    @MockBean
    private PaymentServiceClient paymentServiceClient;

    @BeforeEach
    void setupMocks() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        reset(stationServiceClient, availabilityServiceClient, paymentServiceClient);
        when(stationServiceClient.validateAndQuote(anyLong(), anyLong()))
                .thenAnswer(inv -> new StationChargerValidation(
                        inv.getArgument(0), inv.getArgument(1), true, "AVAILABLE", new BigDecimal("18.0000")));
        when(availabilityServiceClient.getChargerAvailability(anyLong()))
                .thenAnswer(inv -> new ChargerLiveAvailability(
                        String.valueOf(inv.getArgument(0, Long.class)), "AVAILABLE", 2, false));
        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PaymentPreAuthResult.approved(3001L));
        when(paymentServiceClient.refundDeposit(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> new PaymentRefundResult(
                        true,
                        inv.getArgument(2),
                        inv.getArgument(5),
                        "REFUNDED",
                        null));
    }

    @Test
    void shedLockExpiryAndNoShowJobsRunOnceAcrossTwoInstancesAndFreeSlots() {
        LocalDateTime slotStart = LocalDateTime.now().plusHours(2).withNano(0);
        Reservation pendingExpired = Reservation.of(
                "idem-sched-exp", 9001L, "u-exp", slotStart, slotStart.plusMinutes(30));
        pendingExpired.setExpiresAt(Instant.now().minusSeconds(60));
        pendingExpired.setUpdatedAt(Instant.now().minusSeconds(240));
        pendingExpired = reservationRepository.saveAndFlush(pendingExpired);

        LocalDateTime pastStart = LocalDateTime.now().minusMinutes(30).withNano(0);
        Reservation confirmedNoShow = Reservation.of(
                "idem-sched-ns", 9002L, "u-ns", pastStart, pastStart.plusMinutes(45));
        confirmedNoShow.setStatus(ReservationStatus.CONFIRMED);
        confirmedNoShow.setUpdatedAt(Instant.now().minusSeconds(1800));
        confirmedNoShow = reservationRepository.saveAndFlush(confirmedNoShow);

        // Instance 1 runs via Spring AOP @SchedulerLock proxy
        scheduler.runExpiryJob();
        scheduler.runNoShowJob();

        // Simulate a second competing instance backed by the exact same reservation_schema.shedlock table
        JdbcTemplateLockProvider instance2Provider = new JdbcTemplateLockProvider(
                JdbcTemplateLockProvider.Configuration.builder()
                        .withJdbcTemplate(new JdbcTemplate(dataSource))
                        .withTableName("reservation_schema.shedlock")
                        .withLockedByValue("reservation-instance-2")
                        .usingDbTime()
                        .build());
        DefaultLockingTaskExecutor instance2Executor = new DefaultLockingTaskExecutor(instance2Provider);
        AtomicInteger instance2Executions = new AtomicInteger();

        instance2Executor.executeWithLock(
                (Runnable) () -> {
                    instance2Executions.incrementAndGet();
                    scheduler.expireDuePendingPayments();
                },
                new LockConfiguration(
                        Instant.now(), "reservation_expire_pending", Duration.ofMinutes(2), Duration.ofSeconds(5)));

        instance2Executor.executeWithLock(
                (Runnable) () -> {
                    instance2Executions.incrementAndGet();
                    scheduler.markDueNoShows();
                },
                new LockConfiguration(
                        Instant.now(), "reservation_mark_no_show", Duration.ofMinutes(2), Duration.ofSeconds(5)));

        assertThat(scheduler.getExpiryJobRunCount()).isEqualTo(1);
        assertThat(scheduler.getNoShowJobRunCount()).isEqualTo(1);
        assertThat(instance2Executions.get()).isZero();

        Reservation reloadedExpired = reservationRepository.findById(pendingExpired.getId()).orElseThrow();
        Reservation reloadedNoShow = reservationRepository.findById(confirmedNoShow.getId()).orElseThrow();
        assertThat(reloadedExpired.getStatus()).isEqualTo(ReservationStatus.EXPIRED);
        assertThat(reloadedNoShow.getStatus()).isEqualTo(ReservationStatus.NO_SHOW);

        // Slots 9001 and 9002 are freed for new bookings
        ResponseEntity<ReservationResponse> rebook9001 = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(
                        new CreateReservationRequest(
                                9001L, "u-rebook1", slotStart, slotStart.plusMinutes(30),
                                new BigDecimal("100.00"), null, 11L, "INR", "tok_1"),
                        headers("idem-rebook-9001")),
                ReservationResponse.class);
        assertThat(rebook9001.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rebook9001.getBody().status()).isEqualTo(ReservationStatus.CONFIRMED);

        ResponseEntity<ReservationResponse> rebook9002 = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(
                        new CreateReservationRequest(
                                9002L, "u-rebook2", pastStart, pastStart.plusMinutes(45),
                                new BigDecimal("100.00"), null, 11L, "INR", "tok_2"),
                        headers("idem-rebook-9002")),
                ReservationResponse.class);
        assertThat(rebook9002.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rebook9002.getBody().status()).isEqualTo(ReservationStatus.CONFIRMED);

        List<ReservationOutboxEvent> outbox = outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        assertThat(outbox).extracting(ReservationOutboxEvent::getTopic)
                .contains("reservation.expired", "reservation.no_show");
    }

    @Test
    void cancellationRefundsFullBeforeCutoffPartialAfterCutoffAndRejectsCompletedOrCancelled() {
        // 1. Before cutoff (3 hours in future > 60 min cutoff): 100.00 full refund
        LocalDateTime beforeCutoffStart = LocalDateTime.now().plusHours(3).withNano(0);
        ReservationResponse beforeBooked = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(
                        new CreateReservationRequest(
                                9101L, "u-can-1", beforeCutoffStart, beforeCutoffStart.plusMinutes(30),
                                new BigDecimal("100.00"), null, 11L, "INR", "tok_c1"),
                        headers("idem-can-book-1")),
                ReservationResponse.class).getBody();
        assertThat(beforeBooked).isNotNull();
        assertThat(beforeBooked.status()).isEqualTo(ReservationStatus.CONFIRMED);

        ResponseEntity<ReservationResponse> fullCancel = restTemplate.exchange(
                "/reservations/" + beforeBooked.reservationId() + "?reason=Change+of+plan",
                HttpMethod.DELETE,
                new HttpEntity<>(headers("idem-can-del-1")),
                ReservationResponse.class);
        assertThat(fullCancel.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fullCancel.getBody()).isNotNull();
        assertThat(fullCancel.getBody().status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(fullCancel.getBody().refundedAmount()).isEqualByComparingTo("100.00");
        assertThat(fullCancel.getBody().cancellationReason()).contains("FULL_REFUND_BEFORE_CUTOFF");
        verify(paymentServiceClient).refundDeposit(
                any(), any(), any(), any(), any(),
                eq(new BigDecimal("100.00")), any(), any());

        // Cancelling already CANCELLED reservation is rejected (409 Conflict)
        ResponseEntity<ErrorBody> cancelAgain = restTemplate.postForEntity(
                "/reservations/" + beforeBooked.reservationId() + "/cancel",
                new HttpEntity<>(headers("idem-can-again")),
                ErrorBody.class);
        assertThat(cancelAgain.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // 2. After cutoff (20 min in future <= 60 min cutoff): 50% policy refund (50.00 of 100.00)
        LocalDateTime afterCutoffStart = LocalDateTime.now().plusMinutes(20).withNano(0);
        ReservationResponse afterBooked = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(
                        new CreateReservationRequest(
                                9102L, "u-can-2", afterCutoffStart, afterCutoffStart.plusMinutes(30),
                                new BigDecimal("100.00"), null, 11L, "INR", "tok_c2"),
                        headers("idem-can-book-2")),
                ReservationResponse.class).getBody();
        assertThat(afterBooked).isNotNull();

        ResponseEntity<ReservationResponse> partialCancel = restTemplate.postForEntity(
                "/reservations/" + afterBooked.reservationId() + "/cancel?reason=Late+cancel",
                new HttpEntity<>(headers("idem-can-post-2")),
                ReservationResponse.class);
        assertThat(partialCancel.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(partialCancel.getBody()).isNotNull();
        assertThat(partialCancel.getBody().status()).isEqualTo(ReservationStatus.CANCELLED);
        assertThat(partialCancel.getBody().refundedAmount()).isEqualByComparingTo("50.00");
        assertThat(partialCancel.getBody().cancellationReason()).contains("PARTIAL_REFUND_AFTER_CUTOFF");
        verify(paymentServiceClient).refundDeposit(
                any(), any(), any(), any(), any(),
                eq(new BigDecimal("50.00")), any(), any());

        // 3. Cancelling a COMPLETED reservation is rejected (409 Conflict)
        LocalDateTime compStart = LocalDateTime.now().plusHours(5).withNano(0);
        ReservationResponse compBooked = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(
                        new CreateReservationRequest(
                                9103L, "u-can-3", compStart, compStart.plusMinutes(30),
                                new BigDecimal("100.00"), null, 11L, "INR", "tok_c3"),
                        headers("idem-can-book-3")),
                ReservationResponse.class).getBody();
        assertThat(compBooked).isNotNull();

        restTemplate.postForEntity(
                "/reservations/" + compBooked.reservationId() + "/transition",
                new HttpEntity<>(
                        new TransitionReservationRequest(ReservationStatus.IN_PROGRESS, "Started", "session"),
                        headers("idem-comp-start")),
                ReservationResponse.class);
        restTemplate.postForEntity(
                "/reservations/" + compBooked.reservationId() + "/transition",
                new HttpEntity<>(
                        new TransitionReservationRequest(ReservationStatus.COMPLETED, "Finished", "session"),
                        headers("idem-comp-done")),
                ReservationResponse.class);

        ResponseEntity<ErrorBody> cancelCompleted = restTemplate.postForEntity(
                "/reservations/" + compBooked.reservationId() + "/cancel",
                new HttpEntity<>(headers("idem-can-comp")),
                ErrorBody.class);
        assertThat(cancelCompleted.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    private HttpHeaders headers(String idempotencyKey) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("Idempotency-Key", idempotencyKey);
        return h;
    }
}
