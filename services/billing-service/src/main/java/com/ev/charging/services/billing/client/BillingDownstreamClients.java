package com.ev.charging.services.billing.client;

import java.math.BigDecimal;
import java.util.Optional;

public interface BillingDownstreamClients {

    Optional<SessionSnapshot> getSession(Long sessionId);

    Optional<PaymentSnapshot> resolvePayment(Long paymentId, Long reservationId);

    PaymentSnapshot capturePayment(Long paymentId, BigDecimal amount, String idempotencyKey, String traceId);

    PaymentSnapshot refundPayment(
            Long paymentId, BigDecimal amount, String reason, String idempotencyKey, String traceId);

    record SessionSnapshot(
            Long sessionId,
            Long reservationId,
            Long chargerId,
            String userId,
            BigDecimal quotedPricePerKwh,
            BigDecimal energyKwh) {
    }

    record PaymentSnapshot(
            Long paymentId,
            Long reservationId,
            String status,
            BigDecimal amount,
            BigDecimal authorizedAmount,
            BigDecimal capturedAmount,
            BigDecimal refundedAmount,
            String currency) {
    }
}
