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
import com.ev.charging.services.reservation.client.StationServiceClient;
import com.ev.charging.services.reservation.client.StationServiceClient.StationChargerValidation;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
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
        "reservation.scheduler.enabled=false",
        "spring.threads.virtual.enabled=true",
        "server.tomcat.accept-count=300",
        "server.tomcat.max-connections=500"
})
class ReservationBookingFlowIntegrationTest {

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

    @MockBean
    private StationServiceClient stationServiceClient;

    @MockBean
    private AvailabilityServiceClient availabilityServiceClient;

    @MockBean
    private PaymentServiceClient paymentServiceClient;

    @BeforeEach
    void setUpMocks() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        reset(stationServiceClient, availabilityServiceClient, paymentServiceClient);
        when(stationServiceClient.validateAndQuote(anyLong(), anyLong()))
                .thenAnswer(inv -> new StationChargerValidation(
                        inv.getArgument(0), inv.getArgument(1), true, "AVAILABLE", new BigDecimal("18.5000")));
        when(availabilityServiceClient.getChargerAvailability(anyLong()))
                .thenAnswer(inv -> new ChargerLiveAvailability(
                        String.valueOf(inv.getArgument(0, Long.class)), "AVAILABLE", 2, false));
    }

    @Test
    void successfulBookingEndsConfirmedAndPaymentFailureOrTimeoutExpiresAndFreesSlot() {
        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PaymentPreAuthResult.approved(1001L));

        LocalDateTime base = LocalDateTime.now().plusHours(4).withNano(0);
        CreateReservationRequest okReq = new CreateReservationRequest(
                8001L, "driver-ok", base, base.plusMinutes(30),
                new BigDecimal("120.00"), null, 11L, "INR", "tok_ok");
        ResponseEntity<ReservationResponse> okResp = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(okReq, headers("idem-book-ok-1")),
                ReservationResponse.class);

        assertThat(okResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(okResp.getBody()).isNotNull();
        assertThat(okResp.getBody().status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(okResp.getBody().paymentId()).isEqualTo(1001L);
        assertThat(okResp.getBody().quotedPricePerKwh()).isEqualByComparingTo("18.5000");

        // Payment decline -> ends EXPIRED and immediately frees charger 8002 for a subsequent booking
        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PaymentPreAuthResult.declined(1002L, "Insufficient funds"));

        CreateReservationRequest failReq = new CreateReservationRequest(
                8002L, "driver-fail", base, base.plusMinutes(30),
                new BigDecimal("100.00"), null, 11L, "INR", "tok_fail");
        ResponseEntity<ReservationResponse> failResp = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(failReq, headers("idem-book-fail-1")),
                ReservationResponse.class);

        assertThat(failResp.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(failResp.getBody()).isNotNull();
        assertThat(failResp.getBody().status()).isEqualTo(ReservationStatus.EXPIRED);

        // Retry same slot on 8002 with approved payment succeeds because EXPIRED freed the slot
        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PaymentPreAuthResult.approved(1003L));
        ResponseEntity<ReservationResponse> rebookAfterFail = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(failReq, headers("idem-book-fail-rebook")),
                ReservationResponse.class);
        assertThat(rebookAfterFail.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rebookAfterFail.getBody().status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Payment timeout -> 504 GATEWAY_TIMEOUT, ends EXPIRED and frees charger 8003
        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PaymentPreAuthResult.timedOut(1004L, "Gateway timeout"));

        CreateReservationRequest timeoutReq = new CreateReservationRequest(
                8003L, "driver-to", base, base.plusMinutes(30),
                new BigDecimal("100.00"), null, 11L, "INR", "tok_to");
        ResponseEntity<ReservationResponse> timeoutResp = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(timeoutReq, headers("idem-book-to-1")),
                ReservationResponse.class);

        assertThat(timeoutResp.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(timeoutResp.getBody()).isNotNull();
        assertThat(timeoutResp.getBody().status()).isEqualTo(ReservationStatus.EXPIRED);

        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(PaymentPreAuthResult.approved(1005L));
        ResponseEntity<ReservationResponse> rebookAfterTimeout = restTemplate.postForEntity(
                "/reservations",
                new HttpEntity<>(timeoutReq, headers("idem-book-to-rebook")),
                ReservationResponse.class);
        assertThat(rebookAfterTimeout.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rebookAfterTimeout.getBody().status()).isEqualTo(ReservationStatus.CONFIRMED);

        List<ReservationOutboxEvent> outbox = outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        assertThat(outbox).extracting(ReservationOutboxEvent::getTopic)
                .contains("reservation.created", "reservation.confirmed", "reservation.expired");
    }

    @Test
    void twoHundredSimultaneousRequestsForOneSlotProduceExactlyOneConfirmedReservation() throws Exception {
        AtomicLong paySeq = new AtomicLong(2000L);
        when(paymentServiceClient.preAuthorize(any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> PaymentPreAuthResult.approved(paySeq.incrementAndGet()));

        int totalRequests = 200;
        LocalDateTime start = LocalDateTime.now().plusHours(6).withNano(0);
        LocalDateTime end = start.plusMinutes(45);

        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger confirmedCount = new AtomicInteger();
        AtomicInteger conflictCount = new AtomicInteger();
        AtomicInteger otherCount = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>(totalRequests);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < totalRequests; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    CreateReservationRequest req = new CreateReservationRequest(
                            8004L,
                            "driver-200-" + idx,
                            start,
                            end,
                            new BigDecimal("100.00"),
                            new BigDecimal("18.5000"),
                            11L,
                            "INR",
                            "tok_" + idx);
                    ready.countDown();
                    go.await();
                    ResponseEntity<String> r = restTemplate.postForEntity(
                            "/reservations",
                            new HttpEntity<>(req, headers("idem-200-" + idx)),
                            String.class);
                    if (r.getStatusCode() == HttpStatus.CREATED) {
                        confirmedCount.incrementAndGet();
                    } else if (r.getStatusCode() == HttpStatus.CONFLICT) {
                        conflictCount.incrementAndGet();
                    } else {
                        otherCount.incrementAndGet();
                    }
                    return null;
                }));
            }
            ready.await(20, TimeUnit.SECONDS);
            go.countDown();
            for (Future<?> f : futures) {
                f.get(45, TimeUnit.SECONDS);
            }
        }

        assertThat(otherCount.get()).isZero();
        assertThat(confirmedCount.get()).isEqualTo(1);
        assertThat(conflictCount.get()).isEqualTo(totalRequests - 1);

        List<Reservation> persisted = reservationRepository.findByChargerIdOrderByStartTimeAsc(8004L);
        assertThat(persisted).hasSize(1);
        assertThat(persisted.getFirst().getStatus()).isEqualTo(ReservationStatus.CONFIRMED);
        verify(paymentServiceClient, times(1))
                .preAuthorize(any(), eq(persisted.getFirst().getId()), any(), any(), any(), any(), any());
    }

    private HttpHeaders headers(String idempotencyKey) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("Idempotency-Key", idempotencyKey);
        return h;
    }
}
