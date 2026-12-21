package com.ev.charging.services.billing;

import com.ev.charging.services.billing.client.BillingDownstreamClients;
import com.ev.charging.services.billing.client.BillingDownstreamClients.PaymentSnapshot;
import com.ev.charging.services.billing.client.BillingDownstreamClients.SessionSnapshot;
import com.ev.charging.services.billing.dto.InvoiceResponse;
import com.ev.charging.services.billing.kafka.BillingEventConsumer;
import com.ev.charging.services.billing.kafka.BillingOutboxRelay;
import com.ev.charging.services.billing.repository.InvoiceRepository;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.SessionLifecycleEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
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
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "voltgrid.kafka.outbox.enabled=true",
        "voltgrid.kafka.outbox.initial-delay-ms=600000",
        "voltgrid.kafka.outbox.poll-ms=600000"
})
class BillingLifecycleAndOutboxIntegrationTest {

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
    private BillingDownstreamClients downstreamClients;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private BillingEventConsumer billingConsumer;

    @Autowired
    private BillingOutboxRelay outboxRelay;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void consumesSessionCompletedIdempotentlyGeneratesPdfSettlesPaymentHoldAndRelaysOutboxEvents()
            throws Exception {
        // Session saved surge quote = 31.5000/kWh; 10.0000 kWh delivered -> 315.00 + 10.00 = 325.00 subtotal
        // tax (18%) = 58.50 -> total = 383.50; hold = 500.00 -> capture 383.50, release unused 116.50
        when(downstreamClients.getSession(7001L)).thenReturn(Optional.of(new SessionSnapshot(
                7001L, 9001L, 101L, "driver-b-1",
                new BigDecimal("31.5000"), new BigDecimal("10.0000"))));
        when(downstreamClients.resolvePayment(null, 9001L)).thenReturn(Optional.of(new PaymentSnapshot(
                8001L, 9001L, "AUTHORIZED",
                new BigDecimal("500.00"), new BigDecimal("500.00"),
                BigDecimal.ZERO, BigDecimal.ZERO, "INR")));
        when(downstreamClients.capturePayment(
                eq(8001L), eq(new BigDecimal("383.50")), eq("bill-cap-7001-8001"), any()))
                .thenReturn(new PaymentSnapshot(
                        8001L, 9001L, "CAPTURED",
                        new BigDecimal("500.00"), new BigDecimal("500.00"),
                        new BigDecimal("383.50"), BigDecimal.ZERO, "INR"));

        EventEnvelope completedEvent = EventEnvelope.of(
                KafkaTopics.SESSION_COMPLETED,
                "trace-bill-7001",
                "session-service",
                new SessionLifecycleEvent(7001L, 9001L, 101L, "driver-b-1", "COMPLETED", 10.0));
        completedEvent.setEventId("evt-sess-comp-7001");
        String json = objectMapper.writeValueAsString(completedEvent);

        int before = billingConsumer.getProcessedCount();
        kafkaTemplate.send(KafkaTopics.SESSION_COMPLETED, "7001", json).get();
        kafkaTemplate.send(KafkaTopics.SESSION_COMPLETED, "7001", json).get();

        long deadline = System.currentTimeMillis() + 25_000L;
        while (System.currentTimeMillis() < deadline && billingConsumer.getProcessedCount() == before) {
            Thread.sleep(100L);
        }
        Thread.sleep(300L);
        assertThat(billingConsumer.getProcessedCount()).isEqualTo(before + 1);
        verify(downstreamClients, times(1))
                .capturePayment(eq(8001L), eq(new BigDecimal("383.50")), eq("bill-cap-7001-8001"), any());

        // Invoice endpoint verifies exact saved-quote math & settlement
        ResponseEntity<InvoiceResponse> invResp = restTemplate.getForEntity(
                "/billing/invoices/7001", InvoiceResponse.class);
        assertThat(invResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        InvoiceResponse inv = invResp.getBody();
        assertThat(inv).isNotNull();
        assertThat(inv.unitPricePerKwh()).isEqualByComparingTo("31.5000");
        assertThat(inv.energyAmount()).isEqualByComparingTo("315.00");
        assertThat(inv.sessionFee()).isEqualByComparingTo("10.00");
        assertThat(inv.subtotalAmount()).isEqualByComparingTo("325.00");
        assertThat(inv.taxAmount()).isEqualByComparingTo("58.50");
        assertThat(inv.totalAmount()).isEqualByComparingTo("383.50");
        assertThat(inv.platformFeeAmount()).isEqualByComparingTo("32.50");
        assertThat(inv.operatorNetAmount()).isEqualByComparingTo("292.50");
        assertThat(inv.settlementStatus()).isEqualTo("SETTLED");
        assertThat(inv.capturedAmount()).isEqualByComparingTo("383.50");
        assertThat(inv.refundedAmount()).isEqualByComparingTo("116.50");

        // Download & parse real PDF invoice bytes
        ResponseEntity<byte[]> pdfResp = restTemplate.getForEntity("/billing/invoices/7001/pdf", byte[].class);
        assertThat(pdfResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(pdfResp.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PDF);
        assertThat(pdfResp.getBody()).isNotNull();
        try (PDDocument doc = Loader.loadPDF(pdfResp.getBody())) {
            String text = new PDFTextStripper().getText(doc);
            assertThat(text).contains(inv.invoiceNumber());
            assertThat(text).contains("383.50");
            assertThat(text).contains("292.50");
        }

        // Relay outbox -> billing.invoice.generated & billing.settled arrive on Kafka with version & traceId
        outboxRelay.relayOnce();
        List<EventEnvelope> invoiceEvents = pollTopic(KafkaTopics.BILLING_INVOICE_GENERATED, "7001");
        List<EventEnvelope> settledEvents = pollTopic(KafkaTopics.BILLING_SETTLED, "7001");
        assertThat(invoiceEvents).hasSize(1);
        assertThat(invoiceEvents.getFirst().getVersion()).isEqualTo("1.0");
        assertThat(invoiceEvents.getFirst().getTraceId()).isEqualTo("trace-bill-7001");
        assertThat(settledEvents).hasSize(1);

        // Verify processed_events deduplication row and invoice count
        assertThat(invoiceRepository.findBySessionId(7001L)).isPresent();
        Integer processedRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM billing_schema.processed_events WHERE event_id = 'evt-sess-comp-7001'",
                Integer.class);
        assertThat(processedRows).isEqualTo(1);

        // Poison message routes to session.completed.dlq
        kafkaTemplate.send(KafkaTopics.SESSION_COMPLETED, "bad-key", "{\"bad\":\"poison-billing\"}").get();
        assertThat(pollRawTopic(KafkaTopics.dlqTopic(KafkaTopics.SESSION_COMPLETED), "poison-billing"))
                .isNotEmpty();
    }

    private List<EventEnvelope> pollTopic(String topic, String requiredKey) throws Exception {
        List<EventEnvelope> hits = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "bill-test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 10_000L;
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
                ConsumerConfig.GROUP_ID_CONFIG, "bill-dlq-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName(),
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName()))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 15_000L;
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
}
