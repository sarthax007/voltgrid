package com.ev.charging.services.reservation.client;

import java.math.BigDecimal;

/**
 * Downstream client invoking {@code payment-service} pre-authorization, capture, and refund endpoints.
 */
public interface PaymentServiceClient {

    PaymentPreAuthResult preAuthorize(
            String idempotencyKey,
            Long reservationId,
            String userId,
            BigDecimal amount,
            String currency,
            String paymentMethodToken,
            String traceId);

    PaymentRefundResult refundDeposit(
            String captureIdempotencyKey,
            String refundIdempotencyKey,
            Long paymentId,
            String currentPaymentStatus,
            BigDecimal authorizedAmount,
            BigDecimal refundAmount,
            String reason,
            String traceId);

    record PaymentPreAuthResult(
            boolean approved,
            boolean timedOut,
            Long paymentId,
            String paymentStatus,
            String failureReason) {

        public static PaymentPreAuthResult approved(Long paymentId) {
            return new PaymentPreAuthResult(true, false, paymentId, "AUTHORIZED", null);
        }

        public static PaymentPreAuthResult declined(Long paymentId, String reason) {
            return new PaymentPreAuthResult(false, false, paymentId, "FAILED", reason);
        }

        public static PaymentPreAuthResult timedOut(Long paymentId, String reason) {
            return new PaymentPreAuthResult(false, true, paymentId, "FAILED", reason);
        }
    }

    record PaymentRefundResult(
            boolean succeeded,
            Long paymentId,
            BigDecimal refundedAmount,
            String paymentStatus,
            String failureReason) {
    }
}
