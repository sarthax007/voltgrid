package com.ev.charging.services.payment;

import com.ev.charging.services.model.OutboxEvent;
import com.ev.charging.services.model.Payment;
import com.ev.charging.services.payment.dto.CaptureRequest;
import com.ev.charging.services.payment.dto.PaymentResponse;
import com.ev.charging.services.payment.dto.PreAuthRequest;
import com.ev.charging.services.payment.dto.RefundRequest;
import com.ev.charging.services.payment.dto.WebhookAckResponse;
import com.ev.charging.services.payment.gateway.PaymentGateway;
import com.ev.charging.services.payment.gateway.WebhookSignatureService;
import com.ev.charging.services.repository.OutboxEventRepository;
import com.ev.charging.services.repository.PaymentRepository;
import com.ev.charging.services.repository.PaymentWebhookEventRepository;
import com.ev.charging.shared.model.ErrorBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "payment.gateway.mode=success",
        "payment.gateway.webhook-secret=test-webhook-secret-hmac-256"
})
class PaymentLifecycleAndIdempotencyIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private TestRestTemplate restTemplate;

    @SpyBean
    private PaymentGateway paymentGateway;

    @Autowired
    private WebhookSignatureService webhookSignatureService;

    @Autowired
    private PaymentRepository paymentRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private PaymentWebhookEventRepository webhookEventRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void configureHttpClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void enforcesIdempotencyTransitionsOutboxWebhooksAndZeroCardStorage() {
        // Missing Idempotency-Key -> 400 Bad Request
        ResponseEntity<ErrorBody> missingKeyResp = restTemplate.postForEntity(
                "/payments/preauth",
                new PreAuthRequest(1001L, "driver-1", new BigDecimal("500.00"), "INR", "tok_upi_1"),
                ErrorBody.class);
        assertThat(missingKeyResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Pre-authorize with Idempotency-Key (even if caller passes raw card fields, never stored)
        HttpHeaders rawHeaders = jsonHeaders("idem-pre-1001");
        String rawPayloadWithCardAttempt = """
                {
                  "reservationId": 1001,
                  "userId": "driver-1",
                  "amount": 500.00,
                  "currency": "INR",
                  "paymentMethodToken": "tok_card_safe",
                  "cardNumber": "4111111111111111",
                  "cvv": "999"
                }
                """;
        ResponseEntity<PaymentResponse> pre1 = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(rawPayloadWithCardAttempt, rawHeaders),
                PaymentResponse.class);
        assertThat(pre1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        PaymentResponse authorized = pre1.getBody();
        assertThat(authorized).isNotNull();
        assertThat(authorized.status()).isEqualTo(Payment.PaymentStatus.AUTHORIZED);
        assertThat(authorized.authorizedAmount()).isEqualTo(500.0);

        // Identical retry -> same response, gateway invoked only once
        ResponseEntity<PaymentResponse> preRetry = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(new PreAuthRequest(1001L, "driver-1", new BigDecimal("500.00"), "INR", "tok_card_safe"),
                        jsonHeaders("idem-pre-1001")),
                PaymentResponse.class);
        assertThat(preRetry.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(preRetry.getBody()).isNotNull();
        assertThat(preRetry.getBody().paymentId()).isEqualTo(authorized.paymentId());
        assertThat(preRetry.getBody().transactionId()).isEqualTo(authorized.transactionId());
        verify(paymentGateway, times(1)).preAuthorize(any(), any(), any(), any(), any());

        // Same Idempotency-Key with different amount -> 409 Conflict
        ResponseEntity<ErrorBody> conflictResp = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(new PreAuthRequest(1001L, "driver-1", new BigDecimal("650.00"), "INR", "tok_card_safe"),
                        jsonHeaders("idem-pre-1001")),
                ErrorBody.class);
        assertThat(conflictResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Partial capture 420.00 of 500.00 authorized + identical retry
        Long paymentId = authorized.paymentId();
        ResponseEntity<PaymentResponse> cap1 = restTemplate.postForEntity(
                "/payments/" + paymentId + "/capture",
                new HttpEntity<>(new CaptureRequest(new BigDecimal("420.00")), jsonHeaders("idem-cap-1001")),
                PaymentResponse.class);
        assertThat(cap1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cap1.getBody()).isNotNull();
        assertThat(cap1.getBody().status()).isEqualTo(Payment.PaymentStatus.CAPTURED);
        assertThat(cap1.getBody().capturedAmount()).isEqualTo(420.0);

        ResponseEntity<PaymentResponse> capRetry = restTemplate.postForEntity(
                "/payments/" + paymentId + "/capture",
                new HttpEntity<>(new CaptureRequest(new BigDecimal("420.00")), jsonHeaders("idem-cap-1001")),
                PaymentResponse.class);
        assertThat(capRetry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(capRetry.getBody()).isNotNull();
        assertThat(capRetry.getBody().transactionId()).isEqualTo(cap1.getBody().transactionId());
        verify(paymentGateway, times(1)).capture(any(), any(), any(), any());

        // Capturing again with a new key rejects illegal state transition CAPTURED -> CAPTURED
        ResponseEntity<ErrorBody> secondCap = restTemplate.postForEntity(
                "/payments/" + paymentId + "/capture",
                new HttpEntity<>(new CaptureRequest(new BigDecimal("10.00")), jsonHeaders("idem-cap-invalid")),
                ErrorBody.class);
        assertThat(secondCap.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // Refund + identical retry
        ResponseEntity<PaymentResponse> ref1 = restTemplate.postForEntity(
                "/payments/" + paymentId + "/refund",
                new HttpEntity<>(new RefundRequest(new BigDecimal("420.00"), "Cancelled before cutoff"),
                        jsonHeaders("idem-ref-1001")),
                PaymentResponse.class);
        assertThat(ref1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ref1.getBody()).isNotNull();
        assertThat(ref1.getBody().status()).isEqualTo(Payment.PaymentStatus.REFUNDED);
        assertThat(ref1.getBody().refundedAmount()).isEqualTo(420.0);

        ResponseEntity<PaymentResponse> refRetry = restTemplate.postForEntity(
                "/payments/" + paymentId + "/refund",
                new HttpEntity<>(new RefundRequest(new BigDecimal("420.00"), "Cancelled before cutoff"),
                        jsonHeaders("idem-ref-1001")),
                PaymentResponse.class);
        assertThat(refRetry.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(paymentGateway, times(1)).refund(any(), any(), any(), any(), any());

        // Status lookup endpoints
        ResponseEntity<PaymentResponse> statusResp = restTemplate.getForEntity(
                "/payments/" + paymentId, PaymentResponse.class);
        assertThat(statusResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(statusResp.getBody()).isNotNull();
        assertThat(statusResp.getBody().status()).isEqualTo(Payment.PaymentStatus.REFUNDED);

        // Outbox events recorded for authorized, captured, and refunded
        List<OutboxEvent> outboxEvents = outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        assertThat(outboxEvents).extracting(OutboxEvent::getType)
                .contains("payment.authorized", "payment.captured", "payment.refunded");
        assertThat(outboxEvents)
                .allSatisfy(evt -> assertThat(evt.getPayload())
                        .doesNotContain("4111111111111111")
                        .doesNotContain("cardNumber")
                        .doesNotContain("\"cvv\""));

        // Verify no card columns exist in payment_schema.payments
        List<String> columns = jdbcTemplate.queryForList(
                "SELECT column_name FROM information_schema.columns "
                        + "WHERE table_schema = 'payment_schema' AND table_name = 'payments'",
                String.class);
        assertThat(columns).noneMatch(col -> col.contains("card") || col.contains("cvv") || col.contains("pan"));

        // Webhook signature verification & duplicate delivery deduplication
        String webhookPayload = String.format(
                "{\"eventId\":\"evt-dup-1\",\"gatewayRef\":\"%s\",\"eventType\":\"PAYMENT.REFUNDED\"}",
                authorized.gatewayRef());
        HttpHeaders badSigHeaders = new HttpHeaders();
        badSigHeaders.setContentType(MediaType.APPLICATION_JSON);
        badSigHeaders.set("X-Signature", "invalid-hmac");
        ResponseEntity<ErrorBody> badWebhook = restTemplate.postForEntity(
                "/payments/webhooks/gateway",
                new HttpEntity<>(webhookPayload, badSigHeaders),
                ErrorBody.class);
        assertThat(badWebhook.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        HttpHeaders validSigHeaders = new HttpHeaders();
        validSigHeaders.setContentType(MediaType.APPLICATION_JSON);
        validSigHeaders.set("X-Signature", webhookSignatureService.sign(webhookPayload));

        ResponseEntity<WebhookAckResponse> wh1 = restTemplate.postForEntity(
                "/payments/webhooks/gateway",
                new HttpEntity<>(webhookPayload, validSigHeaders),
                WebhookAckResponse.class);
        assertThat(wh1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(wh1.getBody()).isNotNull();
        assertThat(wh1.getBody().processed()).isTrue();

        ResponseEntity<WebhookAckResponse> wh2 = restTemplate.postForEntity(
                "/payments/webhooks/gateway",
                new HttpEntity<>(webhookPayload, validSigHeaders),
                WebhookAckResponse.class);
        assertThat(wh2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(wh2.getBody()).isNotNull();
        assertThat(wh2.getBody().processed()).isFalse();
        assertThat(wh2.getBody().status()).isEqualTo("DUPLICATE_IGNORED");
        assertThat(webhookEventRepository.findByEventId("evt-dup-1")).isPresent();
        assertThat(paymentRepository.findById(paymentId)).isPresent();
    }

    private HttpHeaders jsonHeaders(String idempotencyKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", idempotencyKey);
        return headers;
    }
}
