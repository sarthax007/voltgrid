package com.ev.charging.services.payment.dto;

import com.ev.charging.services.model.Payment;

import java.time.Instant;

/**
 * Payment representation returned by API endpoints. Never contains card or sensitive payment credentials.
 */
public record PaymentResponse(
        Long paymentId,
        Long reservationId,
        String userId,
        String paymentType,
        double amount,
        Double authorizedAmount,
        double capturedAmount,
        double refundedAmount,
        String currency,
        Payment.PaymentStatus status,
        String transactionId,
        String gatewayRef,
        String gatewayMode,
        String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    public static PaymentResponse from(Payment payment) {
        return new PaymentResponse(
                payment.getId(),
                payment.getReservationId(),
                payment.getUserId(),
                payment.getPaymentType(),
                payment.getAmount(),
                payment.getAuthorizedAmount(),
                payment.getCapturedAmount(),
                payment.getRefundedAmount(),
                payment.getCurrency(),
                payment.getStatus(),
                payment.getTransactionId(),
                payment.getGatewayRef(),
                payment.getGatewayMode(),
                payment.getFailureReason(),
                payment.getCreatedAt(),
                payment.getUpdatedAt());
    }
}
