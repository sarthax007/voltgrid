package com.ev.charging.shared.kafka.events;

import java.time.Instant;

public record BillingSettledEvent(
        Long invoiceId,
        Long sessionId,
        Long paymentId,
        String userId,
        Long operatorId,
        Double capturedAmount,
        Double refundedAmount,
        Double platformFeeAmount,
        Double operatorNetAmount,
        String currency,
        String settlementStatus,
        Instant settledAt) {
}
