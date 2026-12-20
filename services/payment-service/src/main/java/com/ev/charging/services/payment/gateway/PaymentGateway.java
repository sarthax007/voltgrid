package com.ev.charging.services.payment.gateway;

import java.math.BigDecimal;

/**
 * Gateway abstraction isolating payment execution from external PSP implementations.
 */
public interface PaymentGateway {

    GatewayResponse preAuthorize(
            String idempotencyKey,
            Long reservationId,
            String userId,
            BigDecimal amount,
            String currency);

    GatewayResponse capture(
            String idempotencyKey,
            String gatewayRef,
            BigDecimal amount,
            String currency);

    GatewayResponse refund(
            String idempotencyKey,
            String gatewayRef,
            BigDecimal amount,
            String currency,
            String reason);

    GatewayResponse getStatus(String gatewayRef);

    String activeMode();
}
