package com.ev.charging.services.notification;

import com.ev.charging.services.notification.channel.EmailChannelSender;
import com.ev.charging.services.notification.channel.SmsChannelSender;
import com.ev.charging.services.notification.dto.NotificationDto;
import com.ev.charging.services.notification.dto.TestNotificationRequest;
import com.ev.charging.services.notification.kafka.NotificationEventConsumer;
import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.services.notification.model.Notification.DeliveryStatus;
import com.ev.charging.services.notification.service.NotificationRetryWorker;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.BillingInvoiceEvent;
import com.ev.charging.shared.kafka.events.PaymentLifecycleEvent;
import com.ev.charging.shared.kafka.events.ReservationLifecycleEvent;
import com.ev.charging.shared.kafka.events.SessionLifecycleEvent;
import com.ev.charging.shared.kafka.events.SettlementPayoutCompletedEvent;
import com.ev.charging.shared.model.EventEnvelope;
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
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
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
        "spring.kafka.consumer.group-id=notification-it-group",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "notification.retry.enabled=false",
        "notification.retry.initial-delay-ms=600000",
        "notification.retry.poll-ms=600000",
        "notification.retry.max-retries=2",
        "notification.retry.base-backoff-ms=10",
        "notification.retry.max-backoff-ms=50"
})
class NotificationLifecycleAndDlqIntegrationTest {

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
    private ObjectMapper objectMapper;

    @Autowired
    private NotificationEventConsumer eventConsumer;

    @Autowired
    private NotificationRetryWorker retryWorker;

    @Autowired
    private SmsChannelSender smsChannelSender;

    @Autowired
    private EmailChannelSender emailChannelSender;

    @Autowired
    private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    @BeforeEach
    void resetSenders() {
        smsChannelSender.resetTestState();
        emailChannelSender.resetTestState();
    }

    @Test
    void processesLifecycleEventsDeduplicatesRetriesFailuresAndRoutesPoisonToDlq() throws Exception {
        waitForKafkaAssignment();

        String driverA = "driver-alpha-" + UUID.randomUUID();

        // 1. Publish all 7 lifecycle events
        EventEnvelope confirmedEnv = EventEnvelope.of(
                KafkaTopics.RESERVATION_CONFIRMED, "tr-n1", "reservation-service",
                new ReservationLifecycleEvent(101L, 1L, 5L, driverA, "CONFIRMED",
                        new BigDecimal("300.00"), BigDecimal.ZERO, null));
        kafkaTemplate.send(KafkaTopics.RESERVATION_CONFIRMED, "101",
                objectMapper.writeValueAsString(confirmedEnv)).get();

        kafkaTemplate.send(KafkaTopics.RESERVATION_CANCELLED, "102",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.RESERVATION_CANCELLED, "tr-n2", "reservation-service",
                        new ReservationLifecycleEvent(102L, 1L, 5L, driverA, "CANCELLED",
                                new BigDecimal("300.00"), new BigDecimal("300.00"), "Cancelled by user")))).get();

        kafkaTemplate.send(KafkaTopics.SESSION_STARTED, "201",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.SESSION_STARTED, "tr-n3", "session-service",
                        new SessionLifecycleEvent(201L, 101L, 5L, driverA, "ACTIVE", 0.0)))).get();

        kafkaTemplate.send(KafkaTopics.SESSION_COMPLETED, "201",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.SESSION_COMPLETED, "tr-n4", "session-service",
                        new SessionLifecycleEvent(201L, 101L, 5L, driverA, "COMPLETED", 24.5)))).get();

        kafkaTemplate.send(KafkaTopics.BILLING_INVOICE_GENERATED, "201",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.BILLING_INVOICE_GENERATED, "tr-n5", "billing-service",
                        new BillingInvoiceEvent(301L, 201L, driverA, 525.00, "INR")))).get();

        kafkaTemplate.send(KafkaTopics.PAYMENT_FAILED, "401",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.PAYMENT_FAILED, "tr-n6", "payment-service",
                        new PaymentLifecycleEvent(401L, 101L, driverA, "FAILED", 300.00, "INR", "gw-fail")))).get();

        kafkaTemplate.send(KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED, "77",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED, "tr-n7", "settlement-service",
                        new SettlementPayoutCompletedEvent(501L, 77L, 4200.00, "INR", "PAID",
                                "PAYOUT-77", List.of(201L), Instant.now())))).get();

        awaitCount(() -> eventConsumer.getProcessedEventsCount() >= 7, 15_000L);

        List<NotificationDto> driverNotifications = fetchNotifications("/notifications?userId=" + driverA);
        // 4 + 4 + 2 + 4 + 2 + 4 = 20 notifications for driverA across the 6 driver events
        assertThat(driverNotifications).hasSize(20);
        assertThat(driverNotifications).allSatisfy(n -> assertThat(n.status()).isEqualTo(DeliveryStatus.SENT));
        assertThat(driverNotifications).anySatisfy(n ->
                assertThat(n.body()).contains("INR 525.00").contains("Receipt #301"));

        List<NotificationDto> operatorEmails = fetchNotifications("/notifications?operatorId=77&channel=EMAIL");
        assertThat(operatorEmails).hasSize(1);
        assertThat(operatorEmails.get(0).templateCode()).isEqualTo("SETTLEMENT_PAYOUT_COMPLETED");
        assertThat(operatorEmails.get(0).body()).contains("INR 4200.00");

        // Mark one IN_APP notification as read and verify unreadOnly filtering
        Long inAppId = driverNotifications.stream()
                .filter(n -> n.channel() == Channel.IN_APP)
                .findFirst()
                .orElseThrow()
                .id();
        ResponseEntity<NotificationDto> readResp = restTemplate.postForEntity(
                "/notifications/" + inAppId + "/read", null, NotificationDto.class);
        assertThat(readResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readResp.getBody()).isNotNull();
        assertThat(readResp.getBody().readAt()).isNotNull();

        List<NotificationDto> unreadInApp = fetchNotifications(
                "/notifications?userId=" + driverA + "&channel=IN_APP&unreadOnly=true");
        assertThat(unreadInApp).noneMatch(n -> n.id().equals(inAppId));

        // 2. Duplicate delivery deduplication: re-sending confirmedEnv does not add duplicate notifications
        kafkaTemplate.send(KafkaTopics.RESERVATION_CONFIRMED, "101",
                objectMapper.writeValueAsString(confirmedEnv)).get();
        awaitCount(() -> eventConsumer.getDeduplicatedEventsCount() >= 1, 10_000L);
        assertThat(fetchNotifications("/notifications?userId=" + driverA)).hasSize(20);

        // 3. Transient SMS failure isolates cleanly from PUSH/EMAIL/IN_APP and recovers on ShedLock retry
        String driverB = "driver-retry-" + UUID.randomUUID();
        smsChannelSender.failNextAttempts(1);
        kafkaTemplate.send(KafkaTopics.PAYMENT_FAILED, "402",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.PAYMENT_FAILED, "tr-retry", "payment-service",
                        new PaymentLifecycleEvent(402L, 103L, driverB, "FAILED", 199.00, "INR", "gw-ret")))).get();

        awaitCount(() -> eventConsumer.getProcessedEventsCount() >= 8, 10_000L);
        List<NotificationDto> retryRows = fetchNotifications("/notifications?userId=" + driverB);
        assertThat(retryRows).hasSize(4);
        assertThat(retryRows).filteredOn(n -> n.channel() != Channel.SMS)
                .allSatisfy(n -> assertThat(n.status()).isEqualTo(DeliveryStatus.SENT));
        NotificationDto failedSms = retryRows.stream()
                .filter(n -> n.channel() == Channel.SMS)
                .findFirst()
                .orElseThrow();
        assertThat(failedSms.status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(failedSms.retryCount()).isEqualTo(1);
        assertThat(failedSms.nextAttemptAt()).isNotNull();

        // Wait briefly past 10 ms backoff and trigger retry worker
        Thread.sleep(50L);
        int retried = retryWorker.processDueRetries();
        assertThat(retried).isGreaterThanOrEqualTo(1);

        List<NotificationDto> smsAfterRetry = fetchNotifications("/notifications?userId=" + driverB + "&channel=SMS");
        assertThat(smsAfterRetry).hasSize(1);
        assertThat(smsAfterRetry.get(0).status()).isEqualTo(DeliveryStatus.SENT);
        assertThat(smsAfterRetry.get(0).nextAttemptAt()).isNull();
        assertThat(smsAfterRetry.get(0).lastError()).isNull();

        // Exhausted failure logs cleanly without blocking healthy subsequent requests
        emailChannelSender.setAlwaysFail(true);
        String driverC = "driver-exhaust-" + UUID.randomUUID();
        ResponseEntity<NotificationDto> failedTestResp = restTemplate.postForEntity(
                "/notifications/test",
                new TestNotificationRequest(driverC, null, Channel.EMAIL, "TEST_FAIL", "Alert", "Body", "tr-ex"),
                NotificationDto.class);
        assertThat(failedTestResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(failedTestResp.getBody()).isNotNull();
        assertThat(failedTestResp.getBody().status()).isEqualTo(DeliveryStatus.FAILED);

        Thread.sleep(50L);
        retryWorker.processDueRetries();
        NotificationDto exhausted = fetchNotifications("/notifications?userId=" + driverC).get(0);
        assertThat(exhausted.status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(exhausted.retryCount()).isEqualTo(2);
        assertThat(exhausted.nextAttemptAt()).isNull();

        // Subsequent SMS dispatch still succeeds immediately despite exhausted EMAIL row
        ResponseEntity<NotificationDto> healthyTestResp = restTemplate.postForEntity(
                "/notifications/test",
                new TestNotificationRequest(driverC, null, Channel.SMS, "TEST_OK", "Alert", "Ok Body", "tr-ok"),
                NotificationDto.class);
        assertThat(healthyTestResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(healthyTestResp.getBody()).isNotNull();
        assertThat(healthyTestResp.getBody().status()).isEqualTo(DeliveryStatus.SENT);

        // 4. Malformed JSON routes cleanly to reservation.confirmed.dlq
        String poisonToken = "poison-notif-" + UUID.randomUUID();
        kafkaTemplate.send(KafkaTopics.RESERVATION_CONFIRMED, "bad-key",
                "{invalid-json:" + poisonToken).get();
        List<String> dlqHits = pollRawTopic(KafkaTopics.dlqTopic(KafkaTopics.RESERVATION_CONFIRMED), poisonToken);
        assertThat(dlqHits).isNotEmpty();

        // Prometheus metrics check
        ResponseEntity<String> metrics = restTemplate.getForEntity("/actuator/prometheus", String.class);
        assertThat(metrics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(metrics.getBody()).contains("voltgrid_notification_sent_total");
        assertThat(metrics.getBody()).contains("voltgrid_notification_deduplicated_total");
    }

    private List<NotificationDto> fetchNotifications(String url) {
        ResponseEntity<List<NotificationDto>> resp = restTemplate.exchange(
                url, HttpMethod.GET, null, new ParameterizedTypeReference<>() { });
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        return resp.getBody();
    }

    private void waitForKafkaAssignment() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            boolean allAssigned = listenerEndpointRegistry.getListenerContainers().stream()
                    .map(MessageListenerContainer::getAssignedPartitions)
                    .allMatch(parts -> parts != null && !parts.isEmpty());
            if (allAssigned) {
                return;
            }
            Thread.sleep(100L);
        }
    }

    private void awaitCount(java.util.function.BooleanSupplier condition, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(100L);
        }
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private List<String> pollRawTopic(String topic, String expectedSubstring) {
        List<String> hits = new ArrayList<>();
        try (KafkaConsumer<String, String> kc = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "notif-dlq-" + UUID.randomUUID(),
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
