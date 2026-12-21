package com.ev.charging.services.session;

import com.ev.charging.services.session.client.SessionDownstreamClients;
import com.ev.charging.services.session.client.SessionDownstreamClients.OperatorChargerStatus;
import com.ev.charging.services.session.client.SessionDownstreamClients.OperatorStartOutcome;
import com.ev.charging.services.session.client.SessionDownstreamClients.OperatorStopOutcome;
import com.ev.charging.services.session.client.SessionDownstreamClients.ReservationSnapshot;
import com.ev.charging.services.session.dto.LiveSessionTelemetryDto;
import com.ev.charging.services.session.dto.MeterReadingDto;
import com.ev.charging.services.session.dto.SessionResponse;
import com.ev.charging.services.session.dto.StartSessionRequest;
import com.ev.charging.services.session.dto.StopSessionRequest;
import com.ev.charging.services.session.kafka.SessionOutboxRelay;
import com.ev.charging.services.session.model.Session;
import com.ev.charging.services.session.model.Session.SessionStatus;
import com.ev.charging.services.session.repository.SessionRepository;
import com.ev.charging.services.session.service.StartingSessionReconciler;
import com.ev.charging.services.session.service.StartingSessionReconciler.ReconcileOutcome;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.model.ErrorBody;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "voltgrid.kafka.outbox.enabled=true",
        "voltgrid.kafka.outbox.initial-delay-ms=600000",
        "voltgrid.kafka.outbox.poll-ms=600000",
        "session.scheduler.enabled=false",
        "session.starting-timeout-seconds=10"
})
class SessionLifecycleAndMeterStreamIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @MockBean
    private SessionDownstreamClients downstreamClients;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private SessionOutboxRelay outboxRelay;

    @Autowired
    private StartingSessionReconciler reconciler;

    @Autowired
    private SessionRepository sessionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void enforcesReservationWindowConfirmsByEventIngestsOrderedOutOfOrderDuplicatesAndCreatesDailyPartitions()
            throws Exception {
        LocalDateTime nowUtc = LocalDateTime.now(ZoneOffset.UTC);

        // 1. Reservation outside valid window (starts 2 hours from now) is rejected
        when(downstreamClients.getReservation(900L)).thenReturn(new ReservationSnapshot(
                900L, 101L, "driver-1", nowUtc.plusHours(2), nowUtc.plusHours(3),
                "CONFIRMED", new BigDecimal("20.0000")));
        ResponseEntity<ErrorBody> earlyStart = restTemplate.postForEntity(
                "/sessions/start",
                new HttpEntity<>(
                        new StartSessionRequest(900L, 101L, "driver-1", "TAG-1", "OCPP_SIM_A", null),
                        headers("idem-early", "trace-early")),
                ErrorBody.class);
        assertThat(earlyStart.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // 2. Reservation inside valid window starts session in STARTING state + supports Idempotency-Key
        when(downstreamClients.getReservation(901L)).thenReturn(new ReservationSnapshot(
                901L, 202L, "driver-1", nowUtc.minusMinutes(5), nowUtc.plusHours(1),
                "CONFIRMED", new BigDecimal("20.0000")));
        when(downstreamClients.startOperatorSession(anyLong(), eq(202L), eq("OCPP_SIM_A"), eq("TAG-1"), any()))
                .thenReturn(new OperatorStartOutcome(
                        true, false, "OCPP_SIM_A", "OCPP_SIM_A-TX-1", "CHARGING", "Accepted"));

        ResponseEntity<SessionResponse> startResp = restTemplate.postForEntity(
                "/sessions/start",
                new HttpEntity<>(
                        new StartSessionRequest(901L, 202L, "driver-1", "TAG-1", "OCPP_SIM_A", null),
                        headers("idem-start-901", "trace-start-901")),
                SessionResponse.class);
        assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        SessionResponse started = startResp.getBody();
        assertThat(started).isNotNull();
        assertThat(started.status()).isEqualTo(SessionStatus.STARTING);
        Long sessionId = started.sessionId();

        // Identical retry returns same session without re-calling operator adapter
        ResponseEntity<SessionResponse> retryResp = restTemplate.postForEntity(
                "/sessions/start",
                new HttpEntity<>(
                        new StartSessionRequest(901L, 202L, "driver-1", "TAG-1", "OCPP_SIM_A", null),
                        headers("idem-start-901", "trace-start-901")),
                SessionResponse.class);
        assertThat(retryResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(retryResp.getBody().sessionId()).isEqualTo(sessionId);
        verify(downstreamClients, times(1)).startOperatorSession(anyLong(), eq(202L), any(), any(), any());

        // 3. Operator charger.status.updated (CHARGING) confirms STARTING -> CHARGING and emits session.started
        EventEnvelope confirmEnvelope = EventEnvelope.of(
                "charger.status_changed",
                "trace-confirm-202",
                "operator-adapter-service",
                Map.of("chargerId", "202", "stationId", 5L, "status", "CHARGING", "freeSlots", 0));
        kafkaTemplate.send(KafkaTopics.CHARGER_STATUS_UPDATED, "202",
                objectMapper.writeValueAsString(confirmEnvelope)).get();

        SessionStatus confirmedStatus = waitForStatus(sessionId, SessionStatus.CHARGING);
        assertThat(confirmedStatus).isEqualTo(SessionStatus.CHARGING);
        outboxRelay.relayOnce();
        assertThat(pollTopic(KafkaTopics.SESSION_STARTED, sessionId.toString())).isNotEmpty();

        // 4. Live meter.values ingestion on future date (2026-12-28): out-of-order + duplicate eventId
        Instant t1 = Instant.parse("2026-12-28T10:01:00Z");
        Instant t2 = Instant.parse("2026-12-28T10:02:00Z");
        Instant t3 = Instant.parse("2026-12-28T10:03:00Z");

        String tick3Json = meterEnvelopeJson("evt-m-3", sessionId, "202", 90.0, 15.0, 3, t3);
        String tick1Json = meterEnvelopeJson("evt-m-1", sessionId, "202", 50.0, 5.0, 1, t1);
        String tick2Json = meterEnvelopeJson("evt-m-2", sessionId, "202", 80.0, 10.0, 2, t2);

        // Send seq 3 twice (duplicate), then delayed seq 1, then seq 2
        kafkaTemplate.send(KafkaTopics.METER_VALUES, sessionId.toString(), tick3Json).get();
        kafkaTemplate.send(KafkaTopics.METER_VALUES, sessionId.toString(), tick3Json).get();
        kafkaTemplate.send(KafkaTopics.METER_VALUES, sessionId.toString(), tick1Json).get();
        kafkaTemplate.send(KafkaTopics.METER_VALUES, sessionId.toString(), tick2Json).get();

        long deadline = System.currentTimeMillis() + 10_000L;
        List<MeterReadingDto> ordered = List.of();
        while (System.currentTimeMillis() < deadline) {
            ordered = restTemplate.exchange(
                    "/sessions/" + sessionId + "/readings",
                    HttpMethod.GET,
                    null,
                    new ParameterizedTypeReference<List<MeterReadingDto>>() { })
                    .getBody();
            if (ordered != null && ordered.size() == 3) {
                break;
            }
            Thread.sleep(100L);
        }

        // Verify readings stored strictly in chronological order
        assertThat(ordered).hasSize(3);
        assertThat(ordered.get(0).seqNo()).isEqualTo(1L);
        assertThat(ordered.get(1).seqNo()).isEqualTo(2L);
        assertThat(ordered.get(2).seqNo()).isEqualTo(3L);

        // Daily partition meter_readings_2026_12_28 created automatically and owns the 3 rows
        Integer partitionCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM session_schema.meter_readings_2026_12_28 WHERE session_id = ?",
                Integer.class,
                sessionId);
        assertThat(partitionCount).isEqualTo(3);

        // 5. Latest energy, power, and cost-so-far readable quickly via Redis live endpoint
        long liveStartNanos = System.nanoTime();
        ResponseEntity<LiveSessionTelemetryDto> liveResp = restTemplate.getForEntity(
                "/sessions/" + sessionId + "/live", LiveSessionTelemetryDto.class);
        long liveMs = (System.nanoTime() - liveStartNanos) / 1_000_000L;
        assertThat(liveResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(liveMs).isLessThan(2000L);
        LiveSessionTelemetryDto live = liveResp.getBody();
        assertThat(live).isNotNull();
        assertThat(live.source()).isEqualTo("REDIS");
        assertThat(live.energyKwh()).isEqualByComparingTo(new BigDecimal("15.0000"));
        assertThat(live.currentPowerKw()).isEqualByComparingTo(new BigDecimal("90.000"));
        // 15.0000 kWh * 20.0000/kWh = 300.0000
        assertThat(live.costSoFar()).isEqualByComparingTo(new BigDecimal("300.0000"));

        // 6. Stop session -> COMPLETED + session.completed emitted via outbox -> Kafka
        when(downstreamClients.stopOperatorSession(eq(sessionId), eq(202L), any(), any(), any()))
                .thenReturn(new OperatorStopOutcome(
                        true, false, "OCPP_SIM_A", 15.0, "AVAILABLE", "Stopped cleanly"));

        ResponseEntity<SessionResponse> stopResp = restTemplate.postForEntity(
                "/sessions/" + sessionId + "/stop",
                new HttpEntity<>(new StopSessionRequest("Driver ended", null), headers("idem-stop-901", "trace-stop")),
                SessionResponse.class);
        assertThat(stopResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stopResp.getBody()).isNotNull();
        assertThat(stopResp.getBody().status()).isEqualTo(SessionStatus.COMPLETED);
        assertThat(stopResp.getBody().energyKwh()).isEqualByComparingTo(new BigDecimal("15.0000"));
        outboxRelay.relayOnce();
        assertThat(pollTopic(KafkaTopics.SESSION_COMPLETED, sessionId.toString())).isNotEmpty();

        // 7. Malformed meter message routes to meter.values.dlq
        kafkaTemplate.send(KafkaTopics.METER_VALUES, "bad-key", "{\"bad\":\"poison-meter\"}").get();
        assertThat(pollRawTopic(KafkaTopics.dlqTopic(KafkaTopics.METER_VALUES), "poison-meter")).isNotEmpty();

        // 8. Stuck STARTING reconciler promotes charger=303 (CHARGING) and fails charger=304 (FAULTED)
        Session stuckPromote = new Session();
        stuckPromote.setReservationId(0L);
        stuckPromote.setChargerId(303L);
        stuckPromote.setUserId("driver-r1");
        stuckPromote.setOperatorCode("OCPP_SIM_A");
        stuckPromote.setStartedAt(Instant.now().minusSeconds(120));
        stuckPromote.setStatus(SessionStatus.STARTING);
        stuckPromote = sessionRepository.saveAndFlush(stuckPromote);

        Session stuckFail = new Session();
        stuckFail.setReservationId(0L);
        stuckFail.setChargerId(304L);
        stuckFail.setUserId("driver-r2");
        stuckFail.setOperatorCode("OCPP_SIM_A");
        stuckFail.setStartedAt(Instant.now().minusSeconds(120));
        stuckFail.setStatus(SessionStatus.STARTING);
        stuckFail = sessionRepository.saveAndFlush(stuckFail);

        when(downstreamClients.getOperatorChargerStatus(eq(303L), any(), any()))
                .thenReturn(new OperatorChargerStatus("303", "OCPP_SIM_A", "CHARGING"));
        when(downstreamClients.getOperatorChargerStatus(eq(304L), any(), any()))
                .thenReturn(new OperatorChargerStatus("304", "OCPP_SIM_A", "FAULTED"));

        ReconcileOutcome outcome = reconciler.reconcileStuckStartingSessions();
        assertThat(outcome.promotedToCharging()).isEqualTo(1);
        assertThat(outcome.failed()).isEqualTo(1);
        assertThat(sessionRepository.findById(stuckPromote.getId()).orElseThrow().getStatus())
                .isEqualTo(SessionStatus.CHARGING);
        assertThat(sessionRepository.findById(stuckFail.getId()).orElseThrow().getStatus())
                .isEqualTo(SessionStatus.FAILED);
    }

    private SessionStatus waitForStatus(Long sessionId, SessionStatus expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000L;
        SessionStatus current = SessionStatus.STARTING;
        while (System.currentTimeMillis() < deadline) {
            current = restTemplate.getForEntity("/sessions/" + sessionId, SessionResponse.class)
                    .getBody().status();
            if (current == expected) {
                break;
            }
            Thread.sleep(100L);
        }
        return current;
    }

    private String meterEnvelopeJson(
            String eventId,
            Long sessionId,
            String chargerId,
            double powerKw,
            double energyKwh,
            long seqNo,
            Instant recordedAt) throws Exception {
        EventEnvelope env = EventEnvelope.of(
                "session.meter_updated",
                "trace-meter-" + seqNo,
                "operator-adapter-service",
                Map.of(
                        "sessionId", sessionId,
                        "chargerId", chargerId,
                        "powerKw", powerKw,
                        "energyKwh", energyKwh,
                        "voltageV", 800.0,
                        "currentA", (powerKw * 1000.0) / 800.0,
                        "socPercent", 50,
                        "seqNo", seqNo,
                        "recordedAt", recordedAt.toString()));
        env.setEventId(eventId);
        return objectMapper.writeValueAsString(env);
    }

    private List<EventEnvelope> pollTopic(String topic, String requiredKey) throws Exception {
        List<EventEnvelope> hits = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "sess-test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 8_000L;
            while (System.currentTimeMillis() < deadline && hits.isEmpty()) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                for (ConsumerRecord<String, String> rec : records) {
                    if (requiredKey.equals(rec.key())) {
                        hits.add(objectMapper.readValue(rec.value(), EventEnvelope.class));
                    }
                }
            }
        }
        return hits;
    }

    private List<String> pollRawTopic(String topic, String expectedSubstring) {
        List<String> hits = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "sess-dlq-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline && hits.isEmpty()) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> rec : records) {
                    if (rec.value() != null && rec.value().contains(expectedSubstring)) {
                        hits.add(rec.value());
                    }
                }
            }
        }
        return hits;
    }

    private static HttpHeaders headers(String idempotencyKey, String traceId) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        h.set("Idempotency-Key", idempotencyKey);
        h.set("X-Trace-Id", traceId);
        return h;
    }
}
