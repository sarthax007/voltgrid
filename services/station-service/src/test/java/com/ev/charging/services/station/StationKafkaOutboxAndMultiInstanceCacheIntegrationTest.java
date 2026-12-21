package com.ev.charging.services.station;

import com.ev.charging.services.model.Operator;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.model.StationOutboxEvent;
import com.ev.charging.services.repository.OperatorRepository;
import com.ev.charging.services.repository.StationOutboxEventRepository;
import com.ev.charging.services.repository.StationRepository;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationRequest;
import com.ev.charging.services.station.geo.GeohashUtil;
import com.ev.charging.services.station.kafka.StationCacheInvalidationConsumer;
import com.ev.charging.services.station.kafka.StationOutboxRelay;
import com.ev.charging.services.station.security.StationUserPrincipal;
import com.ev.charging.services.station.service.StationManagementService;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.OutboxRelaySupport.RelayBatchOutcome;
import com.ev.charging.shared.kafka.events.StationUpdatedEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = StationApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "station.seed.enabled=false",
        "voltgrid.kafka.outbox.enabled=true",
        "voltgrid.kafka.outbox.initial-delay-ms=600000",
        "voltgrid.kafka.outbox.poll-ms=600000",
        "voltgrid.kafka.outbox.base-backoff-ms=100",
        "voltgrid.kafka.outbox.send-timeout-ms=1000",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "station.kafka.instance-group-id=station-cache-invalidator-instance-1"
})
class StationKafkaOutboxAndMultiInstanceCacheIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void externalProperties(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @Autowired
    private OperatorRepository operatorRepository;

    @Autowired
    private StationRepository stationRepository;

    @Autowired
    private StationOutboxEventRepository outboxEventRepository;

    @Autowired
    private StationManagementService managementService;

    @Autowired
    private StationOutboxRelay outboxRelay;

    @Autowired
    private StationCacheInvalidationConsumer consumer;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void verifiesTopicsCrashSafetyBrokerRecoveryDlqDeduplicationAndMultiInstanceL1Invalidation() throws Exception {
        // 1. Canonical topics & DLQs exist on broker
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
            Set<String> topicNames = admin.listTopics().names().get();
            assertThat(topicNames).contains(
                    KafkaTopics.STATION_UPDATED,
                    KafkaTopics.dlqTopic(KafkaTopics.STATION_UPDATED),
                    KafkaTopics.RESERVATION_CONFIRMED,
                    KafkaTopics.PAYMENT_CAPTURED,
                    KafkaTopics.CHARGER_STATUS_UPDATED);
        }

        // Seed operator + initial station
        Operator op = new Operator();
        op.setOperatorCode("OP_K9");
        op.setOwnerUserId(9001L);
        op.setName("Kafka Test Operator");
        op.setApiType(Operator.ApiType.REST);
        op.setCommissionPct(new BigDecimal("10.00"));
        op.setStatus(Operator.OperatorStatus.ACTIVE);
        op = operatorRepository.save(op);
        final Long operatorId = op.getId();

        StationUserPrincipal owner = new StationUserPrincipal(9001L, "op9@voltgrid.in", "op9_user", "OPERATOR");
        StationDetailDto created = managementService.createStation(
                new StationRequest(
                        "ST_K9_01",
                        "Initial Station Name",
                        "Pune",
                        18.5913,
                        73.7389,
                        Station.ConnectorType.CCS2,
                        120,
                        18.0,
                        operatorId,
                        true,
                        Station.ConnectorStatus.AVAILABLE),
                owner);
        Long stationId = created.id();
        outboxRelay.relayOnce();

        // 2. Crash before commit never invents an event (transaction rollback removes both DB change and outbox row)
        int outboxBeforeRollback = outboxEventRepository.findAll().size();
        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(tx -> {
            Station phantom = new Station();
            phantom.setExternalId("ST_PHANTOM");
            phantom.setName("Phantom");
            phantom.setLatitude(18.5);
            phantom.setLongitude(73.7);
            phantom.setGeohash(GeohashUtil.encode(18.5, 73.7, 7));
            phantom.setConnectorType(Station.ConnectorType.CCS2);
            phantom.setPowerKw(60);
            phantom.setPricePerKwh(15.0);
            phantom.setOperatorId("OP_K9");
            phantom.setOperatorPk(operatorId);
            stationRepository.save(phantom);

            StationOutboxEvent phantomOutbox = new StationOutboxEvent();
            phantomOutbox.setAggregateId("99999");
            phantomOutbox.setTraceId(UUID.randomUUID().toString());
            phantomOutbox.setTopic(KafkaTopics.STATION_UPDATED);
            phantomOutbox.setPayload("{\"version\":\"1.0\",\"traceId\":\"phantom\"}");
            outboxEventRepository.save(phantomOutbox);
            throw new IllegalStateException("Simulated crash before DB commit");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(outboxEventRepository.findAll()).hasSize(outboxBeforeRollback);

        // 3. Two-instance test: boot Instance 2 sharing the same Postgres, Redis, and Kafka
        try (ConfigurableApplicationContext instance2Ctx = new SpringApplicationBuilder(StationApplication.class)
                .web(WebApplicationType.SERVLET)
                .run(
                        "--server.port=0",
                        "--voltgrid.env=test",
                        "--voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
                        "--voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--voltgrid.redis.host=" + redis.getHost(),
                        "--voltgrid.redis.port=" + redis.getMappedPort(6379),
                        "--spring.data.redis.host=" + redis.getHost(),
                        "--spring.data.redis.port=" + redis.getMappedPort(6379),
                        "--voltgrid.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                        "--spring.kafka.bootstrap-servers=" + kafka.getBootstrapServers(),
                        "--spring.kafka.admin.auto-create=false",
                        "--spring.kafka.listener.auto-startup=true",
                        "--voltgrid.kafka.outbox.enabled=false",
                        "--voltgrid.kafka.outbox.initial-delay-ms=600000",
                        "--voltgrid.kafka.outbox.poll-ms=600000",
                        "--station.seed.enabled=false",
                        "--station.kafka.instance-group-id=station-cache-invalidator-instance-2")) {

            StationManagementService instance2Mgmt = instance2Ctx.getBean(StationManagementService.class);
            StationCacheInvalidationConsumer instance2Consumer =
                    instance2Ctx.getBean(StationCacheInvalidationConsumer.class);

            // Wait for Instance 2's consumer to assign partitions and drain the earlier STATION_CREATED event
            long initDeadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < initDeadline && instance2Consumer.getInvalidationsApplied() < 1) {
                Thread.sleep(100L);
            }
            assertThat(instance2Consumer.getInvalidationsApplied()).isGreaterThanOrEqualTo(1);

            // Warm Instance 2's in-process L1 Caffeine cache
            StationDetailDto cachedOnInstance2 = instance2Mgmt.getStationDetail(stationId);
            assertThat(cachedOnInstance2.name()).isEqualTo("Initial Station Name");

            // Update station on Instance 1 (commits DB + outbox; Instance 2's L1 still holds stale name)
            managementService.updateStation(
                    stationId,
                    new StationRequest(
                            "ST_K9_01",
                            "Updated By Instance 1",
                            "Pune",
                            18.5913,
                            73.7389,
                            Station.ConnectorType.CCS2,
                            120,
                            19.5,
                            operatorId,
                            true,
                            Station.ConnectorStatus.AVAILABLE),
                    owner);
            assertThat(instance2Mgmt.getStationDetail(stationId).name()).isEqualTo("Initial Station Name");

            // Outbox relay publishes station.updated -> Instance 2 consumes event and clears local L1 cache
            RelayBatchOutcome publishedOutcome = outboxRelay.relayOnce();
            assertThat(publishedOutcome.published()).isGreaterThanOrEqualTo(1);

            long deadline = System.currentTimeMillis() + 10_000L;
            String observedName = "Initial Station Name";
            while (System.currentTimeMillis() < deadline) {
                observedName = instance2Mgmt.getStationDetail(stationId).name();
                if ("Updated By Instance 1".equals(observedName)) {
                    break;
                }
                Thread.sleep(150L);
            }
            assertThat(observedName).isEqualTo("Updated By Instance 1");
        }

        // 4. Broker down -> stays PENDING in outbox with retry_count > 0 -> broker recovers -> PUBLISHED
        kafka.getDockerClient().pauseContainerCmd(kafka.getContainerId()).exec();
        try {
            managementService.updateStation(
                    stationId,
                    new StationRequest(
                            "ST_K9_01",
                            "Saved While Kafka Paused",
                            "Pune",
                            18.5913,
                            73.7389,
                            Station.ConnectorType.CCS2,
                            120,
                            20.0,
                            operatorId,
                            true,
                            Station.ConnectorStatus.AVAILABLE),
                    owner);
            RelayBatchOutcome whileDown = outboxRelay.relayOnce();
            assertThat(whileDown.retried()).isEqualTo(1);
            assertThat(whileDown.published()).isZero();
            assertThat(outboxEventRepository.findByStatusOrderByIdAsc("PENDING")).hasSize(1);
        } finally {
            kafka.getDockerClient().unpauseContainerCmd(kafka.getContainerId()).exec();
        }

        // Wait for backoff window and Kafka broker recovery on CI
        RelayBatchOutcome recovered = null;
        long recoverDeadline = System.currentTimeMillis() + 8_000L;
        while (System.currentTimeMillis() < recoverDeadline) {
            Thread.sleep(250L);
            recovered = outboxRelay.relayOnce();
            if (recovered.published() == 1) {
                break;
            }
        }
        assertThat(recovered).isNotNull();
        assertThat(recovered.published()).isEqualTo(1);
        assertThat(outboxEventRepository.findByStatusOrderByIdAsc("PENDING")).isEmpty();

        // 5. Duplicate consumer handling: send same eventId twice -> processed only once
        int beforeDup = consumer.getInvalidationsApplied();
        EventEnvelope dupEnvelope = EventEnvelope.of(
                KafkaTopics.STATION_UPDATED,
                "trace-dup-1",
                "station-service",
                new StationUpdatedEvent(stationId, operatorId, "DUP_TEST", Instant.now()));
        dupEnvelope.setEventId("fixed-dup-event-id");
        String dupJson = objectMapper.writeValueAsString(dupEnvelope);
        kafkaTemplate.send(KafkaTopics.STATION_UPDATED, stationId.toString(), dupJson).get();
        kafkaTemplate.send(KafkaTopics.STATION_UPDATED, stationId.toString(), dupJson).get();

        long dupDeadline = System.currentTimeMillis() + 8_000L;
        while (System.currentTimeMillis() < dupDeadline && consumer.getInvalidationsApplied() == beforeDup) {
            Thread.sleep(100L);
        }
        Thread.sleep(400L);
        assertThat(consumer.getInvalidationsApplied()).isEqualTo(beforeDup + 1);
        Integer processedRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM station_schema.processed_events WHERE event_id = 'fixed-dup-event-id'",
                Integer.class);
        assertThat(processedRows).isEqualTo(1);

        // 6. Poison message without version/traceId retries and lands in station.updated.dlq
        String poisonJson = "{\"eventId\":\"poison-1\",\"payload\":{\"stationId\":1}}";
        kafkaTemplate.send(KafkaTopics.STATION_UPDATED, "poison-key", poisonJson).get();

        try (KafkaConsumer<String, String> dlqConsumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "dlq-verifier-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            dlqConsumer.subscribe(List.of(KafkaTopics.dlqTopic(KafkaTopics.STATION_UPDATED)));
            boolean dlqReceived = false;
            long dlqDeadline = System.currentTimeMillis() + 20_000L;
            while (System.currentTimeMillis() < dlqDeadline) {
                ConsumerRecords<String, String> records = dlqConsumer.poll(Duration.ofMillis(300));
                for (var rec : records) {
                    if (rec.value().contains("poison-1")) {
                        dlqReceived = true;
                        break;
                    }
                }
                if (dlqReceived) {
                    break;
                }
            }
            assertThat(dlqReceived).isTrue();
        }
    }
}
