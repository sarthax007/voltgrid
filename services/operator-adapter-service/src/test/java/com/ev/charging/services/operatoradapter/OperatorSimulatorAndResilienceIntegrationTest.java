package com.ev.charging.services.operatoradapter;

import com.ev.charging.services.operatoradapter.dto.ConfigureOperatorBehaviorRequest;
import com.ev.charging.services.operatoradapter.dto.OperatorHealthSummaryDto;
import com.ev.charging.services.operatoradapter.dto.SimulatorChargersResponse;
import com.ev.charging.services.operatoradapter.dto.SimulatorStatusChangeRequest;
import com.ev.charging.services.operatoradapter.dto.TriggerTelemetryBurstRequest;
import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.NormalizedChargerStatus;
import com.ev.charging.services.operatoradapter.model.OperatorBehaviorMode;
import com.ev.charging.services.operatoradapter.model.StartSessionCommand;
import com.ev.charging.services.operatoradapter.model.StartSessionResult;
import com.ev.charging.services.operatoradapter.model.StopSessionCommand;
import com.ev.charging.services.operatoradapter.model.StopSessionResult;
import com.ev.charging.services.operatoradapter.simulator.ChargerSimulatorEngine;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "operator-adapter.simulator.initial-chargers=120",
        "operator-adapter.resilience.sliding-window-size=4",
        "operator-adapter.resilience.minimum-number-of-calls=4",
        "operator-adapter.resilience.failure-rate-threshold=50.0",
        "operator-adapter.resilience.wait-duration-in-open-state-ms=30000",
        "operator-adapter.resilience.timeout-ms=300",
        "operator-adapter.resilience.bulkhead-max-concurrent-calls=8",
        "operator-adapter.resilience.read-retry-max-attempts=1"
})
class OperatorSimulatorAndResilienceIntegrationTest {

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void kafkaProps(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ChargerSimulatorEngine simulatorEngine;

    @BeforeEach
    void resetSimulatorState() {
        restTemplate.postForEntity("/simulator/reset", null, Map.class);
    }

    @Test
    void simulatorModelsAtLeast100ChargersExecutesConfigurableStartStopAndPublishesKafkaTelemetry()
            throws Exception {
        // 1. >= 100 modeled chargers across operators
        ResponseEntity<SimulatorChargersResponse> catalog = restTemplate.getForEntity(
                "/simulator/chargers", SimulatorChargersResponse.class);
        assertThat(catalog.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(catalog.getBody()).isNotNull();
        assertThat(catalog.getBody().totalChargers()).isGreaterThanOrEqualTo(100);
        assertThat(catalog.getBody().chargers()).hasSizeGreaterThanOrEqualTo(100);

        // 2. Start & Stop succeed under NORMAL mode + realistic meter burst advances energyKwh & SoC
        ResponseEntity<StartSessionResult> startOk = restTemplate.postForEntity(
                "/operators/sessions/start",
                new StartSessionCommand(5001L, "CHG-001", null, "TAG-DRIVER-1", "trace-op-start-1"),
                StartSessionResult.class);
        assertThat(startOk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(startOk.getBody()).isNotNull();
        assertThat(startOk.getBody().accepted()).isTrue();
        assertThat(startOk.getBody().normalizedStatus()).isEqualTo(NormalizedChargerStatus.CHARGING);

        ResponseEntity<List<MeterReadingSnapshot>> burstResp = restTemplate.exchange(
                "/simulator/sessions/5001/telemetry",
                HttpMethod.POST,
                new org.springframework.http.HttpEntity<>(
                        new TriggerTelemetryBurstRequest("CHG-001", 3, 60, "trace-op-meter-1")),
                new ParameterizedTypeReference<>() { });
        assertThat(burstResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<MeterReadingSnapshot> readings = burstResp.getBody();
        assertThat(readings).hasSize(3);
        assertThat(readings.get(2).energyKwh()).isGreaterThan(readings.get(0).energyKwh());
        assertThat(readings.get(2).powerKw()).isGreaterThan(0.0);
        assertThat(readings.get(2).voltageV()).isGreaterThan(0.0);

        ResponseEntity<StopSessionResult> stopOk = restTemplate.postForEntity(
                "/operators/sessions/stop",
                new StopSessionCommand(5001L, "CHG-001", null,
                        startOk.getBody().operatorSessionRef(), "trace-op-stop-1"),
                StopSessionResult.class);
        assertThat(stopOk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stopOk.getBody()).isNotNull();
        assertThat(stopOk.getBody().accepted()).isTrue();
        assertThat(stopOk.getBody().finalEnergyKwh()).isGreaterThan(0.0);
        assertThat(stopOk.getBody().normalizedStatus()).isEqualTo(NormalizedChargerStatus.AVAILABLE);

        // 3. Start & Stop fail by configuration when startShouldFail/stopShouldFail = true
        restTemplate.postForEntity(
                "/simulator/operators/" + ChargerSimulatorEngine.OPERATOR_OCPP_A + "/behavior",
                new ConfigureOperatorBehaviorRequest(
                        OperatorBehaviorMode.NORMAL, 0L, true, true, false, "Connector locked"),
                Map.class);

        ResponseEntity<StartSessionResult> startFail = restTemplate.postForEntity(
                "/operators/sessions/start",
                new StartSessionCommand(5002L, "CHG-001", null, "TAG-DRIVER-2", "trace-op-start-fail"),
                StartSessionResult.class);
        assertThat(startFail.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(startFail.getBody()).isNotNull();
        assertThat(startFail.getBody().accepted()).isFalse();

        ResponseEntity<StopSessionResult> stopFail = restTemplate.postForEntity(
                "/operators/sessions/stop",
                new StopSessionCommand(5002L, "CHG-001", null, "TX-REF", "trace-op-stop-fail"),
                StopSessionResult.class);
        assertThat(stopFail.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat(stopFail.getBody()).isNotNull();
        assertThat(stopFail.getBody().accepted()).isFalse();

        // 4. Status change & simulator tick emit valid versioned EventEnvelopes to Kafka
        restTemplate.postForEntity(
                "/simulator/chargers/CHG-002/status",
                new SimulatorStatusChangeRequest("IN_USE", 95.5, 0, "trace-op-status-1"),
                ChargerStatusSnapshot.class);
        simulatorEngine.simulateTick();

        List<EventEnvelope> statusEvents = pollTopic(KafkaTopics.CHARGER_STATUS_UPDATED, 2);
        List<EventEnvelope> meterEvents = pollTopic(KafkaTopics.METER_VALUES, 3);
        List<EventEnvelope> failureEvents = pollTopic(KafkaTopics.OPERATOR_COMMAND_FAILED, 2);

        assertThat(statusEvents).hasSizeGreaterThanOrEqualTo(2);
        assertThat(statusEvents).allSatisfy(env -> {
            assertThat(env.getVersion()).isEqualTo("1.0");
            assertThat(env.getTraceId()).isNotBlank();
        });
        assertThat(meterEvents).hasSizeGreaterThanOrEqualTo(3);
        assertThat(failureEvents).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void slowAndFailingOperatorOpensOnlyItsOwnCircuitSetsChargersUnknownAndExportsMetrics() throws Exception {
        // Configure FLAKY_CPO_C to be slow (1200ms >> 300ms timeout) -> triggers TimeLimiter + opens circuit
        restTemplate.postForEntity(
                "/simulator/operators/" + ChargerSimulatorEngine.OPERATOR_FLAKY_C + "/behavior",
                new ConfigureOperatorBehaviorRequest(
                        OperatorBehaviorMode.SLOW, 1200L, false, false, false, "Partner latency spike"),
                Map.class);

        // CHG-003 belongs to FLAKY_CPO_C ((3 - 1) % 3 == 2)
        for (int i = 0; i < 5; i++) {
            ResponseEntity<ChargerStatusSnapshot> resp = restTemplate.getForEntity(
                    "/operators/chargers/CHG-003/status?traceId=trace-slow-" + i,
                    ChargerStatusSnapshot.class);
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(resp.getBody()).isNotNull();
            assertThat(resp.getBody().status()).isEqualTo(NormalizedChargerStatus.UNKNOWN);
        }

        // Health summary shows FLAKY_CPO_C is OPEN while OCPP_SIM_A and REST_CPO_B remain CLOSED
        ResponseEntity<List<OperatorHealthSummaryDto>> healthResp = restTemplate.exchange(
                "/operators/health",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() { });
        assertThat(healthResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<OperatorHealthSummaryDto> summaries = healthResp.getBody();
        assertThat(summaries).isNotNull();

        OperatorHealthSummaryDto flaky = summaries.stream()
                .filter(s -> ChargerSimulatorEngine.OPERATOR_FLAKY_C.equals(s.operatorCode()))
                .findFirst().orElseThrow();
        OperatorHealthSummaryDto ocppA = summaries.stream()
                .filter(s -> ChargerSimulatorEngine.OPERATOR_OCPP_A.equals(s.operatorCode()))
                .findFirst().orElseThrow();
        OperatorHealthSummaryDto restB = summaries.stream()
                .filter(s -> ChargerSimulatorEngine.OPERATOR_REST_B.equals(s.operatorCode()))
                .findFirst().orElseThrow();

        assertThat(flaky.circuitBreakerState()).isEqualTo("OPEN");
        assertThat(ocppA.circuitBreakerState()).isEqualTo("CLOSED");
        assertThat(restB.circuitBreakerState()).isEqualTo("CLOSED");

        // All chargers under FLAKY_CPO_C now show UNKNOWN
        ResponseEntity<SimulatorChargersResponse> flakyChargers = restTemplate.getForEntity(
                "/simulator/chargers?operatorCode=" + ChargerSimulatorEngine.OPERATOR_FLAKY_C,
                SimulatorChargersResponse.class);
        assertThat(flakyChargers.getBody()).isNotNull();
        assertThat(flakyChargers.getBody().chargers()).isNotEmpty();
        assertThat(flakyChargers.getBody().chargers())
                .allSatisfy(ch -> assertThat(ch.status()).isEqualTo(NormalizedChargerStatus.UNKNOWN));

        // Healthy operators remain fast and unaffected (< 500ms)
        long healthyStartNanos = System.nanoTime();
        ResponseEntity<StartSessionResult> healthyStart = restTemplate.postForEntity(
                "/operators/sessions/start",
                new StartSessionCommand(6001L, "CHG-002", null, "TAG-FAST", "trace-healthy-op"),
                StartSessionResult.class);
        long elapsedMs = (System.nanoTime() - healthyStartNanos) / 1_000_000L;
        assertThat(healthyStart.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(healthyStart.getBody()).isNotNull();
        assertThat(healthyStart.getBody().accepted()).isTrue();
        assertThat(elapsedMs).isLessThan(500L);

        // Breaker states are exported to /actuator/prometheus
        ResponseEntity<String> prom = restTemplate.getForEntity("/actuator/prometheus", String.class);
        assertThat(prom.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(prom.getBody()).contains("resilience4j_circuitbreaker_state");
        assertThat(prom.getBody()).contains("voltgrid_operator_circuit_state");
        assertThat(prom.getBody()).contains(ChargerSimulatorEngine.OPERATOR_FLAKY_C);

        // UNKNOWN status events for CHG-003 were emitted onto Kafka
        List<EventEnvelope> statusEvents = pollTopic(KafkaTopics.CHARGER_STATUS_UPDATED, 5);
        boolean foundFlakyUnknown = statusEvents.stream().anyMatch(env -> {
            JsonNode payload = objectMapper.valueToTree(env.getPayload());
            return "CHG-003".equals(payload.path("chargerId").asText())
                    && "UNKNOWN".equals(payload.path("status").asText());
        });
        assertThat(foundFlakyUnknown).isTrue();
    }

    private List<EventEnvelope> pollTopic(String topic, int minRecords) throws Exception {
        List<EventEnvelope> collected = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "op-test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 8_000L;
            while (System.currentTimeMillis() < deadline && collected.size() < minRecords) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(200));
                for (ConsumerRecord<String, String> rec : records) {
                    collected.add(objectMapper.readValue(rec.value(), EventEnvelope.class));
                }
            }
        }
        return collected;
    }
}
