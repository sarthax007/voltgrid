package com.ev.charging.services.payment.gateway;

import java.math.BigDecimal;

public record GatewayResponse(
        GatewayOutcome outcome,
        String gatewayRef,
        String transactionId,
        BigDecimal processedAmount,
        String failureCode,
        String failureMessage,
        long latencyMs) {

    public boolean isSuccess() {
        return outcome == GatewayOutcome.SUCCESS;
    }
}
