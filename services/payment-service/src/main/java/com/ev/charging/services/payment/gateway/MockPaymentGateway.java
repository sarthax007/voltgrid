package com.ev.charging.services.payment.gateway;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;

/**
 * Deterministic mock payment gateway supporting {@code success}, {@code failure}/{@code decline},
 * {@code slow}, {@code timeout}, and {@code duplicate_webhook} modes via {@code payment.gateway.mode}.
 */
@Component
@RequiredArgsConstructor
@EnableConfigurationProperties(PaymentGatewayProperties.class)
public class MockPaymentGateway implements PaymentGateway {

    private final PaymentGatewayProperties properties;

    @Override
    public GatewayResponse preAuthorize(
            String idempotencyKey,
            Long reservationId,
            String userId,
            BigDecimal amount,
            String currency) {
        return execute("PREAUTH", idempotencyKey, null, amount);
    }

    @Override
    public GatewayResponse capture(
            String idempotencyKey,
            String gatewayRef,
            BigDecimal amount,
            String currency) {
        return execute("CAPTURE", idempotencyKey, gatewayRef, amount);
    }

    @Override
    public GatewayResponse refund(
            String idempotencyKey,
            String gatewayRef,
            BigDecimal amount,
            String currency,
            String reason) {
        return execute("REFUND", idempotencyKey, gatewayRef, amount);
    }

    @Override
    public GatewayResponse getStatus(String gatewayRef) {
        String mode = activeMode();
        if ("failure".equals(mode) || "decline".equals(mode)) {
            return new GatewayResponse(
                    GatewayOutcome.DECLINED,
                    gatewayRef,
                    null,
                    BigDecimal.ZERO,
                    "INSUFFICIENT_FUNDS",
                    "Mock gateway declined payment",
                    1L);
        }
        if ("timeout".equals(mode)) {
            return new GatewayResponse(
                    GatewayOutcome.TIMEOUT,
                    gatewayRef,
                    null,
                    BigDecimal.ZERO,
                    "GATEWAY_TIMEOUT",
                    "Mock gateway status check timed out",
                    properties.getTimeoutMs());
        }
        String txnId = deterministicUuid("STATUS:" + gatewayRef);
        return new GatewayResponse(GatewayOutcome.SUCCESS, gatewayRef, txnId, BigDecimal.ZERO, null, null, 1L);
    }

    @Override
    public String activeMode() {
        String configured = properties.getMode();
        return configured == null ? "success" : configured.trim().toLowerCase(Locale.ROOT);
    }

    private GatewayResponse execute(
            String operation,
            String idempotencyKey,
            String existingGatewayRef,
            BigDecimal amount) {
        long startNs = System.nanoTime();
        String mode = activeMode();
        String ref = existingGatewayRef != null && !existingGatewayRef.isBlank()
                ? existingGatewayRef
                : "gw_" + sha256Prefix("REF:" + idempotencyKey, 16);
        String txnId = deterministicUuid(operation + ":" + idempotencyKey);

        switch (mode) {
            case "failure", "decline" -> {
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                return new GatewayResponse(
                        GatewayOutcome.DECLINED,
                        ref,
                        null,
                        BigDecimal.ZERO,
                        "INSUFFICIENT_FUNDS",
                        "Mock gateway declined payment (insufficient funds)",
                        elapsedMs);
            }
            case "timeout" -> {
                long waitMs = Math.min(properties.getSlowDelayMs(), properties.getTimeoutMs() + 25L);
                sleepMillis(waitMs);
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                return new GatewayResponse(
                        GatewayOutcome.TIMEOUT,
                        ref,
                        null,
                        BigDecimal.ZERO,
                        "GATEWAY_TIMEOUT",
                        "Mock gateway request timed out after " + elapsedMs + " ms",
                        elapsedMs);
            }
            case "slow" -> {
                sleepMillis(properties.getSlowDelayMs());
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                return new GatewayResponse(GatewayOutcome.SUCCESS, ref, txnId, amount, null, null, elapsedMs);
            }
            case "success", "duplicate_webhook" -> {
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                return new GatewayResponse(GatewayOutcome.SUCCESS, ref, txnId, amount, null, null, elapsedMs);
            }
            default -> throw new IllegalStateException("Unsupported payment.gateway.mode: " + mode);
        }
    }

    private void sleepMillis(long millis) {
        if (millis <= 0L) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during mock gateway delay", ex);
        }
    }

    private static String sha256Prefix(String input, int length) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, length);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String deterministicUuid(String seed) {
        return UUID.nameUUIDFromBytes(seed.getBytes(StandardCharsets.UTF_8)).toString();
    }
}
