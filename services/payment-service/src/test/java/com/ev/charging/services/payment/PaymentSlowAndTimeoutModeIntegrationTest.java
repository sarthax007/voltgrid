package com.ev.charging.services.payment;

import com.ev.charging.services.model.OutboxEvent;
import com.ev.charging.services.model.Payment;
import com.ev.charging.services.payment.dto.PaymentResponse;
import com.ev.charging.services.payment.dto.PreAuthRequest;
import com.ev.charging.services.payment.gateway.PaymentGatewayProperties;
import com.ev.charging.services.repository.OutboxEventRepository;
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
        "payment.gateway.mode=slow",
        "payment.gateway.slow-delay-ms=250",
        "payment.gateway.timeout-ms=100"
})
class PaymentSlowAndTimeoutModeIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private PaymentGatewayProperties gatewayProperties;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Test
    void slowAndTimeoutModesBehaveDeterministicallyByConfiguration() {
        gatewayProperties.setMode("slow");
        HttpHeaders slowHeaders = new HttpHeaders();
        slowHeaders.setContentType(MediaType.APPLICATION_JSON);
        slowHeaders.set("Idempotency-Key", "idem-slow-3001");

        long startNs = System.nanoTime();
        ResponseEntity<PaymentResponse> slowResp = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(new PreAuthRequest(3001L, "driver-3", new BigDecimal("200.00"), "INR", "tok_slow"),
                        slowHeaders),
                PaymentResponse.class);
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertThat(slowResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(slowResp.getBody()).isNotNull();
        assertThat(slowResp.getBody().status()).isEqualTo(Payment.PaymentStatus.AUTHORIZED);
        assertThat(elapsedMs).isGreaterThanOrEqualTo(220L);

        gatewayProperties.setMode("timeout");
        HttpHeaders timeoutHeaders = new HttpHeaders();
        timeoutHeaders.setContentType(MediaType.APPLICATION_JSON);
        timeoutHeaders.set("Idempotency-Key", "idem-timeout-3002");

        ResponseEntity<PaymentResponse> timeoutResp = restTemplate.postForEntity(
                "/payments/preauth",
                new HttpEntity<>(new PreAuthRequest(3002L, "driver-3", new BigDecimal("200.00"), "INR", "tok_to"),
                        timeoutHeaders),
                PaymentResponse.class);
        assertThat(timeoutResp.getStatusCode()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
        assertThat(timeoutResp.getBody()).isNotNull();
        assertThat(timeoutResp.getBody().status()).isEqualTo(Payment.PaymentStatus.FAILED);
        assertThat(timeoutResp.getBody().failureReason()).contains("timed out");

        List<OutboxEvent> events = outboxEventRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        assertThat(events).extracting(OutboxEvent::getType)
                .containsExactly("payment.authorized", "payment.failed");
    }
}
