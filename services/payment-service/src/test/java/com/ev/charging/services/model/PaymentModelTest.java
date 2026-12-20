package com.ev.charging.services.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentModelTest {

    @Test
    void paymentFactoryInitializesPendingStatus() {
        Payment payment = Payment.of("idem-123", 250.0, "success");

        assertThat(payment.getIdempotencyKey()).isEqualTo("idem-123");
        assertThat(payment.getStatus()).isEqualTo(Payment.PaymentStatus.PENDING);
        assertThat(payment.getGatewayMode()).isEqualTo("success");
    }
}
