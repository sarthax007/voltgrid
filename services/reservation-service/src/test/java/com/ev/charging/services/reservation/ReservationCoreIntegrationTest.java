package com.ev.charging.services.reservation;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.model.ReservationOutboxEvent;
import com.ev.charging.services.repository.ReservationOutboxEventRepository;
import com.ev.charging.services.repository.ReservationRepository;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import com.ev.charging.services.reservation.dto.TransitionReservationRequest;
import com.ev.charging.services.reservation.lock.SlotLockHandle;
import com.ev.charging.services.reservation.lock.SlotLockService;
import com.ev.charging.shared.model.ErrorBody;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "reservation.orchestration.enabled=false"
})
class ReservationCoreIntegrationTest {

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
    private SlotLockService slotLockService;

    @Test
    @Order(1)
    void stateTransitionsRecordHistoryOutboxAndRejectIllegalTransitions() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 9, 0);
        CreateReservationRequest req = new CreateReservationRequest(
                4001L, "driver-sm-1", start, start.plusMinutes(30),
                new BigDecimal("100.00"), new BigDecimal("18.5000"));

        ResponseEntity<ReservationResponse> created = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(req, headers("idem-sm-create-1")),
                ReservationResponse.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody()).isNotNull();
        Long id = created.getBody().reservationId();
        assertThat(created.getBody().status()).isEqualTo(ReservationStatus.PENDING_PAYMENT);

        ResponseEntity<ReservationResponse> confirmed = restTemplate.postForEntity(
                "/reservations/" + id + "/confirm",
                new HttpEntity<>(headers("idem-sm-confirm-1")),
                ReservationResponse.class);
        assertThat(confirmed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(confirmed.getBody().status()).isEqualTo(ReservationStatus.CONFIRMED);

        ResponseEntity<ReservationResponse> inProgress = restTemplate.postForEntity(
                "/reservations/" + id + "/transition",
                new HttpEntity<>(
                        new TransitionReservationRequest(ReservationStatus.IN_PROGRESS, "QR scanned", "session-svc"),
                        headers("idem-sm-start-1")),
                ReservationResponse.class);
        assertThat(inProgress.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(inProgress.getBody().status()).isEqualTo(ReservationStatus.IN_PROGRESS);

        ResponseEntity<ReservationResponse> completed = restTemplate.postForEntity(
                "/reservations/" + id + "/transition",
                new HttpEntity<>(
                        new TransitionReservationRequest(ReservationStatus.COMPLETED, "Charging finished", "session"),
                        headers("idem-sm-complete-1")),
                ReservationResponse.class);
        assertThat(completed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(completed.getBody().status()).isEqualTo(ReservationStatus.COMPLETED);
        assertThat(completed.getBody().transitions()).hasSize(4);
        assertThat(completed.getBody().transitions())
                .allSatisfy(t -> {
                    assertThat(t.reason()).isNotBlank();
                    assertThat(t.transitionedAt()).isNotNull();
                });

        // Terminal state COMPLETED cannot transition to CANCELLED
        ResponseEntity<ErrorBody> illegal = restTemplate.postForEntity(
                "/reservations/" + id + "/cancel?reason=Too+late",
                new HttpEntity<>(headers("idem-sm-illegal-1")),
                ErrorBody.class);
        assertThat(illegal.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        List<ReservationOutboxEvent> outbox = outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        assertThat(outbox).extracting(ReservationOutboxEvent::getTopic)
                .contains("reservation.created", "reservation.confirmed", "reservation.started",
                        "reservation.completed");
    }

    @Test
    @Order(2)
    void databaseExclusionConstraintBlocksActiveOverlapWhileCancelledAndExpiredReleaseSlot() {
        LocalDateTime base = LocalDateTime.of(2026, 12, 21, 11, 0);
        Reservation active = Reservation.of("idem-db-a1", 5001L, "u-1", base, base.plusMinutes(30));
        active = reservationRepository.saveAndFlush(active);

        // Bypass Redis and locks completely: direct DB save of overlapping range fails with constraint violation
        Reservation overlap = Reservation.of(
                "idem-db-a2", 5001L, "u-2", base.plusMinutes(15), base.plusMinutes(45));
        overlap.setStatus(ReservationStatus.CONFIRMED);
        assertThatThrownBy(() -> reservationRepository.saveAndFlush(overlap))
                .isInstanceOf(DataIntegrityViolationException.class);

        // Adjacent slot [11:30, 12:00) does not overlap [11:00, 11:30)
        Reservation adjacent = Reservation.of(
                "idem-db-adj", 5001L, "u-3", base.plusMinutes(30), base.plusMinutes(60));
        assertThat(reservationRepository.saveAndFlush(adjacent).getId()).isNotNull();

        // Transitioning active reservation to CANCELLED frees [11:00, 11:30)
        active.setStatus(ReservationStatus.CANCELLED);
        reservationRepository.saveAndFlush(active);

        Reservation rebookedAfterCancel = Reservation.of(
                "idem-db-rebook1", 5001L, "u-4", base, base.plusMinutes(30));
        rebookedAfterCancel = reservationRepository.saveAndFlush(rebookedAfterCancel);
        assertThat(rebookedAfterCancel.getId()).isNotNull();

        // Transitioning to EXPIRED also frees [11:00, 11:30)
        rebookedAfterCancel.setStatus(ReservationStatus.EXPIRED);
        reservationRepository.saveAndFlush(rebookedAfterCancel);

        Reservation rebookedAfterExpiry = Reservation.of(
                "idem-db-rebook2", 5001L, "u-5", base, base.plusMinutes(30));
        assertThat(reservationRepository.saveAndFlush(rebookedAfterExpiry).getId()).isNotNull();
    }

    @Test
    @Order(3)
    void lockAllowsSingleWinnerOwnerOnlyReleaseAndExpiresWhenOwnerCrashes() throws Exception {
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 14, 0);
        LocalDateTime end = start.plusMinutes(30);

        int callers = 40;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Optional<SlotLockHandle>>> futures = new ArrayList<>(callers);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return slotLockService.tryAcquire(5501L, start, end);
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();

            List<SlotLockHandle> winners = new ArrayList<>();
            for (Future<Optional<SlotLockHandle>> f : futures) {
                f.get(10, TimeUnit.SECONDS).ifPresent(winners::add);
            }
            assertThat(winners).hasSize(1);
            SlotLockHandle winner = winners.getFirst();
            assertThat(winner.backend()).isEqualTo(SlotLockHandle.LockBackend.REDIS);

            // Wrong owner cannot release lock
            SlotLockHandle forged = new SlotLockHandle(
                    winner.lockKey(), "wrong-owner-token", SlotLockHandle.LockBackend.REDIS);
            assertThat(slotLockService.release(forged)).isFalse();

            // Real owner releases lock
            assertThat(slotLockService.release(winner)).isTrue();
        }

        // Crashed owner lock (1-second TTL, never released) expires so a new caller can acquire it
        SlotLockHandle crashedOwner = slotLockService
                .tryAcquire(5502L, start, end, Duration.ofSeconds(1))
                .orElseThrow();
        assertThat(slotLockService.tryAcquire(5502L, start, end)).isEmpty();

        Thread.sleep(1300L);
        assertThat(slotLockService.release(crashedOwner)).isFalse();

        Optional<SlotLockHandle> newOwner = slotLockService.tryAcquire(5502L, start, end);
        assertThat(newOwner).isPresent();
        slotLockService.release(newOwner.get());
    }

    @Test
    @Order(4)
    void concurrentOverlappingCreatesAndIdempotencyEnforceSingleWinner() throws Exception {
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 16, 0);
        LocalDateTime end = start.plusMinutes(45);

        // Idempotency replay & conflict check
        CreateReservationRequest baseReq = new CreateReservationRequest(
                6001L, "driver-idem", start, end, new BigDecimal("150.00"), new BigDecimal("19.0000"));
        ResponseEntity<ReservationResponse> first = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(baseReq, headers("idem-core-fixed")),
                ReservationResponse.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getBody()).isNotNull();

        ResponseEntity<ReservationResponse> replay = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(baseReq, headers("idem-core-fixed")),
                ReservationResponse.class);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getBody().reservationId()).isEqualTo(first.getBody().reservationId());

        CreateReservationRequest mismatchedReq = new CreateReservationRequest(
                6001L, "driver-idem", start, end, new BigDecimal("250.00"), new BigDecimal("19.0000"));
        ResponseEntity<ErrorBody> conflict = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(mismatchedReq, headers("idem-core-fixed")),
                ErrorBody.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Concurrent 50 requests on overlapping slot (charger 6002): exactly 1 wins, 49 fail with 409
        int concurrentCallers = 50;
        CountDownLatch ready = new CountDownLatch(concurrentCallers);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(concurrentCallers);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < concurrentCallers; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    CreateReservationRequest req = new CreateReservationRequest(
                            6002L,
                            "driver-race-" + idx,
                            start,
                            end,
                            new BigDecimal("100.00"),
                            new BigDecimal("18.0000"));
                    ready.countDown();
                    go.await();
                    ResponseEntity<String> r = restTemplate.postForEntity(
                            "/reservations",
                            new HttpEntity<>(req, headers("idem-race-" + idx)),
                            String.class);
                    if (r.getStatusCode() == HttpStatus.CREATED) {
                        createdCount.incrementAndGet();
                    } else if (r.getStatusCode() == HttpStatus.CONFLICT) {
                        conflictCount.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await(15, TimeUnit.SECONDS);
            go.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(createdCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(concurrentCallers - 1);
        assertThat(reservationRepository.findByChargerIdOrderByStartTimeAsc(6002L)).hasSize(1);
    }

    @Test
    @Order(5)
    void whenRedisIsStoppedDatabaseRowLockFallbackPreventsDoubleBooking() throws Exception {
        redis.stop();
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 19, 0);
        LocalDateTime end = start.plusMinutes(30);

        int callers = 20;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger winners = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(callers);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < callers; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    CreateReservationRequest req = new CreateReservationRequest(
                            7001L,
                            "driver-dbfallback-" + idx,
                            start,
                            end,
                            new BigDecimal("100.00"),
                            new BigDecimal("18.0000"));
                    ready.countDown();
                    go.await();
                    ResponseEntity<String> r = restTemplate.postForEntity(
                            "/reservations",
                            new HttpEntity<>(req, headers("idem-dbfb-" + idx)),
                            String.class);
                    if (r.getStatusCode() == HttpStatus.CREATED) {
                        winners.incrementAndGet();
                    } else if (r.getStatusCode() == HttpStatus.CONFLICT) {
                        conflicts.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            go.countDown();
            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(winners.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(callers - 1);
        assertThat(reservationRepository.findByChargerIdOrderByStartTimeAsc(7001L)).hasSize(1);
    }

    private HttpHeaders headers(String idempotencyKey) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("Idempotency-Key", idempotencyKey);
        return h;
    }
}
