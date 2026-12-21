package com.ev.charging.services.settlement;

import com.ev.charging.services.settlement.client.SettlementDownstreamClients;
import com.ev.charging.services.settlement.client.SettlementDownstreamClients.PaymentState;
import com.ev.charging.services.settlement.client.SettlementDownstreamClients.ReservationState;
import com.ev.charging.services.settlement.dto.PayoutDto;
import com.ev.charging.services.settlement.dto.ReconciliationRequest;
import com.ev.charging.services.settlement.dto.ReconciliationRequest.InvoiceCheckItem;
import com.ev.charging.services.settlement.dto.ReconciliationRequest.PaymentCheckItem;
import com.ev.charging.services.settlement.dto.ReconciliationRequest.ReservationCheckItem;
import com.ev.charging.services.settlement.dto.ReconciliationRunDto;
import com.ev.charging.services.settlement.dto.RunSettlementRequest;
import com.ev.charging.services.settlement.kafka.SettlementEventConsumer;
import com.ev.charging.services.settlement.kafka.SettlementOutboxRelay;
import com.ev.charging.services.settlement.model.Payout.PayoutStatus;
import com.ev.charging.services.settlement.repository.PayoutItemRepository;
import com.ev.charging.services.settlement.repository.PayoutRepository;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.BillingSettledEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "voltgrid.kafka.outbox.enabled=true",
        "voltgrid.kafka.outbox.initial-delay-ms=600000",
        "voltgrid.kafka.outbox.poll-ms=600000",
        "settlement.scheduler.enabled=false",
        "settlement.reconciliation.alert-threshold=1"
})
class SettlementBatchAndReconciliationIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void kafkaProps(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
    }

    @MockBean
    private SettlementDownstreamClients downstreamClients;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private SettlementEventConsumer consumer;

    @Autowired
    private SettlementOutboxRelay outboxRelay;

    @Autowired
    private PayoutRepository payoutRepository;

    @Autowired
    private PayoutItemRepository payoutItemRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void runsIdempotentOperatorPayoutsEmitsKafkaEventsAndReconcilesDiscrepancies() throws Exception {
        Instant t1 = Instant.parse("2026-12-21T08:00:00Z");
        Instant t2 = Instant.parse("2026-12-21T09:00:00Z");
        Instant t3 = Instant.parse("2026-12-21T09:30:00Z");

        // 1. Ingest billing.settled events (two sessions for operator 7, one for operator 8)
        int before = consumer.getSettledConsumedCount();
        sendSettled("evt-s-1001", 1001L, 7L, 200.00, 150.00, t1);
        sendSettled("evt-s-1001", 1001L, 7L, 200.00, 150.00, t1); // duplicate ignored
        sendSettled("evt-s-1002", 1002L, 7L, 320.00, 250.00, t2);
        sendSettled("evt-s-1003", 1003L, 8L, 120.00, 90.00, t3);

        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline && consumer.getSettledConsumedCount() < before + 3) {
            Thread.sleep(100L);
        }
        assertThat(consumer.getSettledConsumedCount()).isEqualTo(before + 3);

        when(downstreamClients.postOperatorPayoutLedger(anyString(), anyLong(), anyLong(), any(), anyString(), any()))
                .thenAnswer(inv -> inv.getArgument(0, String.class));

        // 2. Run settlement for period -> creates exact payouts linked to sessions & ledger txns
        Instant periodStart = Instant.parse("2026-12-21T00:00:00Z");
        Instant periodEnd = Instant.parse("2026-12-21T23:59:59Z");
        ResponseEntity<List<PayoutDto>> run1 = restTemplate.exchange(
                "/settlements/run",
                HttpMethod.POST,
                new HttpEntity<>(new RunSettlementRequest(periodStart, periodEnd, null)),
                new ParameterizedTypeReference<>() { });
        assertThat(run1.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<PayoutDto> payouts = run1.getBody();
        assertThat(payouts).hasSize(2);

        PayoutDto op7Payout = payouts.stream().filter(p -> p.operatorId().equals(7L)).findFirst().orElseThrow();
        PayoutDto op8Payout = payouts.stream().filter(p -> p.operatorId().equals(8L)).findFirst().orElseThrow();
        assertThat(op7Payout.status()).isEqualTo(PayoutStatus.PAID);
        assertThat(op7Payout.amount()).isEqualByComparingTo("400.00");
        assertThat(op7Payout.sessionIds()).containsExactlyInAnyOrder(1001L, 1002L);
        assertThat(op7Payout.ledgerTxnId()).startsWith("PAYOUT-");
        assertThat(op8Payout.amount()).isEqualByComparingTo("90.00");
        assertThat(op8Payout.sessionIds()).containsExactly(1003L);
        assertThat(payoutItemRepository.findByPayoutId(op7Payout.payoutId())).hasSize(2);

        // Running settlement a second time for same period produces ZERO duplicate payouts
        ResponseEntity<List<PayoutDto>> run2 = restTemplate.exchange(
                "/settlements/run",
                HttpMethod.POST,
                new HttpEntity<>(new RunSettlementRequest(periodStart, periodEnd, null)),
                new ParameterizedTypeReference<>() { });
        assertThat(run2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(payoutRepository.count()).isEqualTo(2);
        verify(downstreamClients, times(2))
                .postOperatorPayoutLedger(anyString(), anyLong(), anyLong(), any(), anyString(), any());

        // Relay outbox -> settlement.ready & settlement.payout.completed arrive on Kafka
        outboxRelay.relayOnce();
        assertThat(pollTopic(KafkaTopics.SETTLEMENT_READY, "7")).hasSize(1);
        assertThat(pollTopic(KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED, "7")).hasSize(1);

        // 3. Reconciliation detects and flags mismatches + auto-repairs captured payment
        when(downstreamClients.fetchReservation(555L))
                .thenReturn(Optional.of(new ReservationState(555L, "PENDING_PAYMENT", 777L)));
        when(downstreamClients.repairReservationToConfirmed(eq(555L), anyString(), any()))
                .thenReturn(true);
        when(downstreamClients.fetchPaymentForReservation(666L))
                .thenReturn(Optional.of(new PaymentState(778L, 666L, "FAILED", BigDecimal.ZERO)));
        when(downstreamClients.fetchLedgerPostedTotalForTxn("SETTLE-SESS-1001"))
                .thenReturn(Optional.of(new BigDecimal("200.00")));
        when(downstreamClients.fetchLedgerPostedTotalForTxn("SETTLE-SESS-1002"))
                .thenReturn(Optional.of(new BigDecimal("320.00")));
        when(downstreamClients.fetchLedgerPostedTotalForTxn("SETTLE-SESS-1003"))
                .thenReturn(Optional.of(new BigDecimal("120.00")));
        when(downstreamClients.fetchLedgerPostedTotalForTxn("SETTLE-SESS-9999"))
                .thenReturn(Optional.empty());
        when(downstreamClients.fetchLedgerPostedTotalForTxn(op7Payout.ledgerTxnId()))
                .thenReturn(Optional.of(new BigDecimal("400.00")));
        when(downstreamClients.fetchLedgerPostedTotalForTxn(op8Payout.ledgerTxnId()))
                .thenReturn(Optional.of(new BigDecimal("90.00")));

        ReconciliationRunDto recon = restTemplate.postForEntity(
                "/settlements/reconciliation/run",
                new ReconciliationRequest(
                        List.of(new PaymentCheckItem(777L, 555L, "CAPTURED", new BigDecimal("200.00"))),
                        List.of(new ReservationCheckItem(666L, "CONFIRMED", null)),
                        List.of(new InvoiceCheckItem(9999L, new BigDecimal("118.00"))),
                        true),
                ReconciliationRunDto.class).getBody();

        assertThat(recon).isNotNull();
        assertThat(recon.discrepancyCount()).isEqualTo(3);
        assertThat(recon.repairedCount()).isEqualTo(1);
        assertThat(recon.alertTriggered()).isTrue();
        assertThat(recon.status()).isEqualTo("ALERT_RAISED");

        ResponseEntity<List<ReconciliationRunDto>> reports = restTemplate.exchange(
                "/settlements/reconciliation",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() { });
        assertThat(reports.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(reports.getBody()).isNotEmpty();

        String prom = restTemplate.getForEntity("/actuator/prometheus", String.class).getBody();
        assertThat(prom).contains("voltgrid_reconciliation_discrepancies_total");
        assertThat(prom).contains("voltgrid_reconciliation_alert_active");

        // Poison billing.settled payload routes to DLQ
        kafkaTemplate.send(KafkaTopics.BILLING_SETTLED, "bad-key", "{\"bad\":\"poison-settle\"}").get();
        assertThat(pollRawTopic(KafkaTopics.dlqTopic(KafkaTopics.BILLING_SETTLED), "poison-settle")).isNotEmpty();
    }

    private void sendSettled(
            String eventId,
            Long sessionId,
            Long operatorId,
            double captured,
            double opNet,
            Instant settledAt) throws Exception {
        EventEnvelope env = EventEnvelope.of(
                KafkaTopics.BILLING_SETTLED,
                "trace-set-" + sessionId,
                "billing-service",
                new BillingSettledEvent(
                        sessionId, sessionId, sessionId, "driver-1", operatorId,
                        captured, 0.0, 20.0, opNet, "INR", "SETTLED", settledAt));
        env.setEventId(eventId);
        kafkaTemplate.send(KafkaTopics.BILLING_SETTLED, sessionId.toString(),
                objectMapper.writeValueAsString(env)).get();
    }

    private List<EventEnvelope> pollTopic(String topic, String requiredKey) throws Exception {
        List<EventEnvelope> hits = new ArrayList<>();
        try (KafkaConsumer<String, String> kc = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "settle-test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            kc.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 10_000L;
            while (System.currentTimeMillis() < deadline && hits.isEmpty()) {
                ConsumerRecords<String, String> records = kc.poll(Duration.ofMillis(200));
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
        try (KafkaConsumer<String, String> kc = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "settle-dlq-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            kc.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 15_000L;
            while (System.currentTimeMillis() < deadline && hits.isEmpty()) {
                ConsumerRecords<String, String> records = kc.poll(Duration.ofMillis(250));
                for (ConsumerRecord<String, String> rec : records) {
                    if (rec.value() != null && rec.value().contains(expectedSubstring)) {
                        hits.add(rec.value());
                    }
                }
            }
        }
        return hits;
    }
}
