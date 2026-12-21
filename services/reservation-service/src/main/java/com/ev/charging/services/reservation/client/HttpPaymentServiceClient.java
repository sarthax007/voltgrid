package com.ev.charging.services.reservation.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * HTTP client invoking {@code payment-service} pre-authorization, capture, and refund APIs.
 */
@Slf4j
@Component
public class HttpPaymentServiceClient implements PaymentServiceClient {

    private final RestClient paymentRestClient;
    private final ObjectMapper objectMapper;

    public HttpPaymentServiceClient(
            @Qualifier("paymentRestClient") RestClient paymentRestClient,
            ObjectMapper objectMapper) {
        this.paymentRestClient = paymentRestClient;
        this.objectMapper = objectMapper;
    }

    @Override
    public PaymentPreAuthResult preAuthorize(
            String idempotencyKey,
            Long reservationId,
            String userId,
            BigDecimal amount,
            String currency,
            String paymentMethodToken,
            String traceId) {
        Map<String, Object> body = Map.of(
                "reservationId", reservationId,
                "userId", userId,
                "amount", amount,
                "currency", currency != null ? currency : "INR",
                "paymentMethodToken", paymentMethodToken != null ? paymentMethodToken : "tok_wallet_default");

        try {
            return paymentRestClient.post()
                    .uri("/payments/preauth")
                    .contentType(MediaType.APPLICATION_JSON)
                    .header("Idempotency-Key", idempotencyKey)
                    .header("X-Trace-Id", traceId != null ? traceId : idempotencyKey)
                    .body(body)
                    .exchange((req, res) -> {
                        PaymentPayload payload = parseBody(res.getBody().readAllBytes());
                        int code = res.getStatusCode().value();
                        if (code >= 200 && code < 300 && payload != null && "AUTHORIZED".equals(payload.status())) {
                            return PaymentPreAuthResult.approved(payload.paymentId());
                        }
                        Long paymentId = payload != null ? payload.paymentId() : null;
                        String reason = payload != null && payload.failureReason() != null
                                ? payload.failureReason()
                                : "Payment gateway failed with status " + code;
                        if (code == HttpStatus.GATEWAY_TIMEOUT.value() || code == HttpStatus.REQUEST_TIMEOUT.value()) {
                            return PaymentPreAuthResult.timedOut(paymentId, reason);
                        }
                        return PaymentPreAuthResult.declined(paymentId, reason);
                    });
        } catch (Exception ex) {
            log.warn("Payment pre-auth transport error for reservationId={}: {}", reservationId, ex.getMessage());
            return PaymentPreAuthResult.timedOut(null, "Payment gateway call timed out or failed: " + ex.getMessage());
        }
    }

    @Override
    public PaymentRefundResult refundDeposit(
            String captureIdempotencyKey,
            String refundIdempotencyKey,
            Long paymentId,
            String currentPaymentStatus,
            BigDecimal authorizedAmount,
            BigDecimal refundAmount,
            String reason,
            String traceId) {
        if (paymentId == null || refundAmount == null || refundAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return new PaymentRefundResult(true, paymentId, BigDecimal.ZERO, currentPaymentStatus, null);
        }

        try {
            if ("AUTHORIZED".equalsIgnoreCase(currentPaymentStatus)) {
                BigDecimal captureAmount = (authorizedAmount != null && authorizedAmount.compareTo(refundAmount) >= 0)
                        ? authorizedAmount
                        : refundAmount;
                PaymentRefundResult capResult = postOperation(
                        "/payments/" + paymentId + "/capture",
                        captureIdempotencyKey,
                        Map.of("amount", captureAmount),
                        traceId);
                if (!capResult.succeeded()) {
                    return capResult;
                }
            }

            return postOperation(
                    "/payments/" + paymentId + "/refund",
                    refundIdempotencyKey,
                    Map.of("amount", refundAmount, "reason", reason != null ? reason : "Reservation cancelled"),
                    traceId);
        } catch (Exception ex) {
            log.warn("Payment refund call failed for paymentId={}: {}", paymentId, ex.getMessage());
            return new PaymentRefundResult(
                    false, paymentId, BigDecimal.ZERO, currentPaymentStatus, ex.getMessage());
        }
    }

    private PaymentRefundResult postOperation(
            String uri,
            String idempotencyKey,
            Map<String, Object> body,
            String traceId) {
        return paymentRestClient.post()
                .uri(uri)
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", idempotencyKey)
                .header("X-Trace-Id", traceId != null ? traceId : idempotencyKey)
                .body(body)
                .exchange((req, res) -> {
                    PaymentPayload payload = parseBody(res.getBody().readAllBytes());
                    int code = res.getStatusCode().value();
                    if (code >= 200 && code < 300 && payload != null) {
                        return new PaymentRefundResult(
                                true,
                                payload.paymentId(),
                                BigDecimal.valueOf(payload.refundedAmount()),
                                payload.status(),
                                null);
                    }
                    String err = payload != null && payload.failureReason() != null
                            ? payload.failureReason()
                            : "Payment service error HTTP " + code;
                    return new PaymentRefundResult(false, payload != null ? payload.paymentId() : null,
                            BigDecimal.ZERO, payload != null ? payload.status() : "FAILED", err);
                });
    }

    private PaymentPayload parseBody(byte[] raw) {
        if (raw == null || raw.length == 0) {
            return null;
        }
        try {
            return objectMapper.readValue(new String(raw, StandardCharsets.UTF_8), PaymentPayload.class);
        } catch (IOException ex) {
            return null;
        }
    }

    private record PaymentPayload(
            Long paymentId,
            String status,
            double refundedAmount,
            String failureReason) {
    }
}
