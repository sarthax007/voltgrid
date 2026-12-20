package com.ev.charging.services.payment;

import com.ev.charging.services.model.OutboxEvent;
import com.ev.charging.services.model.Payment;
import com.ev.charging.services.payment.dto.PaymentResponse;
import com.ev.charging.services.payment.dto.PreAuthRequest;
import com.ev.charging.services.repository.OutboxEventRepository;
import com.ev.charging.shared.model.ErrorBody;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "payment.gateway.mode=failure"
})
class PaymentFailureModeIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    void failureModeStoresFailedStateWritesOutboxAndRejectsCapture() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", "idem-fail-2001");

        ResponseEntity<PaymentResponse> resp = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(new PreAuthRequest(2001L, "driver-2", new BigDecimal("300.00"), "INR", "tok_fail"),
                        headers),
                PaymentResponse.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().status()).isEqualTo(Payment.PaymentStatus.FAILED);
        assertThat(resp.getBody().failureReason()).contains("declined");

        // Idempotent retry replays stored 402 FAILED response
        ResponseEntity<PaymentResponse> retry = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(new PreAuthRequest(2001L, "driver-2", new BigDecimal("300.00"), "INR", "tok_fail"),
                        headers),
                PaymentResponse.class);
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.PAYMENT_REQUIRED);
        assertThat(retry.getBody()).isNotNull();
        assertThat(retry.getBody().paymentId()).isEqualTo(resp.getBody().paymentId());

        // Attempting to capture a FAILED payment returns 409 Conflict
        HttpHeaders capHeaders = new HttpHeaders();
        capHeaders.setContentType(MediaType.APPLICATION_JSON);
        capHeaders.set("Idempotency-Key", "idem-fail-cap-2001");
        ResponseEntity<ErrorBody> captureRejected = restTemplate.postForEntity(
                "/payments/" + resp.getBody().paymentId() + "/capture",
                new HttpEntity<>("{}", capHeaders),
                ErrorBody.class);
        assertThat(captureRejected.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        List<OutboxEvent> outboxEvents = outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        assertThat(outboxEvents).extracting(OutboxEvent::getType).containsExactly("payment.failed");
    }
}
