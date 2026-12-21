package com.ev.charging.services.ledger;

import com.ev.charging.services.ledger.dto.AccountBalanceDto;
import com.ev.charging.services.ledger.dto.LedgerEntryDto;
import com.ev.charging.services.ledger.dto.PostTransactionRequest;
import com.ev.charging.services.ledger.dto.PostTransactionRequest.EntryLine;
import com.ev.charging.services.ledger.dto.PostTransactionRequest.Side;
import com.ev.charging.services.ledger.kafka.LedgerEventConsumer;
import com.ev.charging.services.ledger.kafka.LedgerOutboxRelay;
import com.ev.charging.services.ledger.model.Account.AccountType;
import com.ev.charging.services.ledger.service.LedgerIntegrityChecker.LedgerIntegrityReport;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.BillingSettledEvent;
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
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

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
        "ledger.scheduler.enabled=false"
})
class LedgerJournalAndIntegrityIntegrationTest {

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

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private LedgerEventConsumer consumer;

    @Autowired
    private LedgerOutboxRelay outboxRelay;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void enforcesDoubleEntryBalanceConsumesBillingSettledReversesTransactionsAndDetectsImbalance()
            throws Exception {
        // 1. Unbalanced posting is rejected (422)
        PostTransactionRequest unbalanced = new PostTransactionRequest(
                "TXN-BAD-1",
                "REF-BAD",
                "MANUAL",
                "INR",
                List.of(
                        new EntryLine(AccountType.PAYMENT_CLEARING, "PLATFORM", Side.DEBIT,
                                new BigDecimal("100.00"), "Debit"),
                        new EntryLine(AccountType.OPERATOR_PAYABLE, "7", Side.CREDIT,
                                new BigDecimal("99.00"), "Short credit")));
        ResponseEntity<ErrorBody> rejected = restTemplate.postForEntity(
                "/ledger/transactions", unbalanced, ErrorBody.class);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        // 2. Duplicate billing.settled Kafka events post balanced 4-leg journal exactly once
        EventEnvelope settled = EventEnvelope.of(
                KafkaTopics.BILLING_SETTLED,
                "trace-led-501",
                "billing-service",
                new BillingSettledEvent(
                        90L, 501L, 801L, "driver-1", 7L,
                        383.50, 116.50, 32.50, 292.50, "INR", "SETTLED", Instant.now()));
        settled.setEventId("evt-led-settle-501");
        String json = objectMapper.writeValueAsString(settled);

        int before = consumer.getProcessedCount();
        kafkaTemplate.send(KafkaTopics.BILLING_SETTLED, "501", json).get();
        kafkaTemplate.send(KafkaTopics.BILLING_SETTLED, "501", json).get();

        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline && consumer.getProcessedCount() == before) {
            Thread.sleep(100L);
        }
        Thread.sleep(300L);
        assertThat(consumer.getProcessedCount()).isEqualTo(before + 1);

        ResponseEntity<List<LedgerEntryDto>> entriesResp = restTemplate.exchange(
                "/ledger/entries?referenceId=SESSION-501",
                HttpMethod.GET,
                null,
                new ParameterizedTypeReference<>() { });
        assertThat(entriesResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<LedgerEntryDto> entries = entriesResp.getBody();
        assertThat(entries).hasSize(4);

        BigDecimal sumDebits = entries.stream().map(LedgerEntryDto::debit).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumCredits = entries.stream().map(LedgerEntryDto::credit).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sumDebits).isEqualByComparingTo("383.5000");
        assertThat(sumCredits).isEqualByComparingTo("383.5000");

        AccountBalanceDto opBal = restTemplate.getForEntity(
                "/ledger/accounts/lookup/balance?accountType=OPERATOR_PAYABLE&ownerId=7",
                AccountBalanceDto.class).getBody();
        assertThat(opBal).isNotNull();
        assertThat(opBal.netBalance()).isEqualByComparingTo("292.50");

        // 3. Reversing entries cancel the original transaction cleanly without updates/deletes
        ResponseEntity<List<LedgerEntryDto>> revResp = restTemplate.exchange(
                "/ledger/transactions/SETTLE-SESS-501/reverse?reason=Adjustment",
                HttpMethod.POST,
                null,
                new ParameterizedTypeReference<>() { });
        assertThat(revResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(revResp.getBody()).hasSize(4);

        AccountBalanceDto opAfterRev = restTemplate.getForEntity(
                "/ledger/accounts/lookup/balance?accountType=OPERATOR_PAYABLE&ownerId=7",
                AccountBalanceDto.class).getBody();
        assertThat(opAfterRev).isNotNull();
        assertThat(opAfterRev.netBalance()).isEqualByComparingTo("0.00");

        // Outbox emits ledger.entry.posted events to Kafka
        outboxRelay.relayOnce();
        assertThat(pollTopic(KafkaTopics.LEDGER_ENTRY_POSTED, "SETTLE-SESS-501")).isNotEmpty();

        // 4. Integrity check passes cleanly when balanced, then alerts if raw imbalanced row exists
        LedgerIntegrityReport cleanReport = restTemplate.getForEntity(
                "/ledger/integrity/check", LedgerIntegrityReport.class).getBody();
        assertThat(cleanReport).isNotNull();
        assertThat(cleanReport.balanced()).isTrue();

        jdbcTemplate.update(
                "INSERT INTO ledger_schema.ledger_entries (txn_id, account_id, debit, credit, description) "
                        + "VALUES ('TXN-CORRUPT', ?, 50.0000, 0.0000, 'Injected imbalance')",
                opBal.accountId());

        LedgerIntegrityReport alertReport = restTemplate.getForEntity(
                "/ledger/integrity/check", LedgerIntegrityReport.class).getBody();
        assertThat(alertReport).isNotNull();
        assertThat(alertReport.balanced()).isFalse();
        assertThat(alertReport.imbalancedTransactionCount()).isEqualTo(1);
        assertThat(alertReport.imbalancedTxnIds()).containsExactly("TXN-CORRUPT");

        String prom = restTemplate.getForEntity("/actuator/prometheus", String.class).getBody();
        assertThat(prom).contains("voltgrid_ledger_imbalance_detected_total");

        // 5. Poison message routes to billing.settled.dlq
        kafkaTemplate.send(KafkaTopics.BILLING_SETTLED, "bad-key", "{\"bad\":\"poison-ledger\"}").get();
        assertThat(pollRawTopic(KafkaTopics.dlqTopic(KafkaTopics.BILLING_SETTLED), "poison-ledger")).isNotEmpty();
    }

    private List<EventEnvelope> pollTopic(String topic, String requiredKey) throws Exception {
        List<EventEnvelope> hits = new ArrayList<>();
        try (KafkaConsumer<String, String> kc = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "led-test-" + UUID.randomUUID(),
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
                ConsumerConfig.GROUP_ID_CONFIG, "led-dlq-" + UUID.randomUUID(),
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
