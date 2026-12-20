package com.ev.charging.services.payment.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MockGatewayAndWebhookSignatureUnitTest {

    @Test
    void mockGatewaySwitchesModesDeterministically() {
        PaymentGatewayProperties props = new PaymentGatewayProperties();
        MockPaymentGateway gateway = new MockPaymentGateway(props);

        props.setMode("success");
        GatewayResponse ok = gateway.preAuthorize("k1", 10L, "u1", new BigDecimal("100.00"), "INR");
        assertThat(ok.outcome()).isEqualTo(GatewayOutcome.SUCCESS);
        assertThat(ok.gatewayRef()).startsWith("gw_");
        assertThat(ok.transactionId()).isNotBlank();

        props.setMode("failure");
        GatewayResponse failed = gateway.preAuthorize("k2", 10L, "u1", new BigDecimal("100.00"), "INR");
        assertThat(failed.outcome()).isEqualTo(GatewayOutcome.DECLINED);
        assertThat(failed.failureCode()).isEqualTo("INSUFFICIENT_FUNDS");

        props.setMode("slow");
        props.setSlowDelayMs(120L);
        GatewayResponse slow = gateway.preAuthorize("k3", 10L, "u1", new BigDecimal("100.00"), "INR");
        assertThat(slow.outcome()).isEqualTo(GatewayOutcome.SUCCESS);
        assertThat(slow.latencyMs()).isGreaterThanOrEqualTo(100L);

        props.setMode("timeout");
        props.setTimeoutMs(80L);
        props.setSlowDelayMs(200L);
        GatewayResponse timeout = gateway.preAuthorize("k4", 10L, "u1", new BigDecimal("100.00"), "INR");
        assertThat(timeout.outcome()).isEqualTo(GatewayOutcome.TIMEOUT);
        assertThat(timeout.failureCode()).isEqualTo("GATEWAY_TIMEOUT");
    }

    @Test
    void hmacWebhookSignatureValidatesAndRejectsTampering() {
        PaymentGatewayProperties props = new PaymentGatewayProperties();
        props.setWebhookSecret("super-secret-hmac-key");
        WebhookSignatureService service = new WebhookSignatureService(props);

        String payload = "{\"eventId\":\"evt-1\",\"gatewayRef\":\"gw_123\",\"eventType\":\"PAYMENT.CAPTURED\"}";
        String sig = service.sign(payload);

        service.verifyOrThrow(sig, payload);
        service.verifyOrThrow("sha256=" + sig, payload);

        assertThatThrownBy(() -> service.verifyOrThrow("deadbeef", payload))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("401");

        assertThatThrownBy(() -> service.verifyOrThrow(sig, payload.replace("CAPTURED", "REFUNDED")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("401");

        assertThatThrownBy(() -> service.verifyOrThrow(null, payload))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("401");
    }
}
