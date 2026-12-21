package com.ev.charging.services.billing.client;

import com.ev.charging.services.billing.config.BillingProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Component
public class RestClientBillingDownstreamClients implements BillingDownstreamClients {

    private final RestClient paymentClient;
    private final RestClient sessionClient;

    public RestClientBillingDownstreamClients(BillingProperties properties, RestClient.Builder builder) {
        this.paymentClient = builder
                .clone()
                .baseUrl(properties.getClients().getPaymentBaseUrl())
                .build();
        this.sessionClient = builder
                .clone()
                .baseUrl(properties.getClients().getSessionBaseUrl())
                .build();
    }

    @Bean
    static RestClientCustomizer billingRestClientTimeoutCustomizer(BillingProperties properties) {
        return builder -> {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(properties.getClients().getConnectTimeoutMs());
            rf.setReadTimeout(properties.getClients().getReadTimeoutMs());
            builder.requestFactory(rf);
        };
    }

    @Override
    public Optional<SessionSnapshot> getSession(Long sessionId) {
        if (sessionId == null || sessionId <= 0) {
            return Optional.empty();
        }
        try {
            SessionSnapshot snap = sessionClient.get()
                    .uri("/sessions/{id}", sessionId)
                    .retrieve()
                    .body(SessionSnapshot.class);
            return Optional.ofNullable(snap);
        } catch (Exception ex) {
            log.debug("Session lookup fallback for session={}: {}", sessionId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<PaymentSnapshot> resolvePayment(Long paymentId, Long reservationId) {
        try {
            if (paymentId != null && paymentId > 0) {
                return Optional.ofNullable(paymentClient.get()
                        .uri("/payments/{id}", paymentId)
                        .retrieve()
                        .body(PaymentSnapshot.class));
            }
            if (reservationId != null && reservationId > 0) {
                List<PaymentSnapshot> payments = paymentClient.get()
                        .uri("/payments?reservationId={resId}", reservationId)
                        .retrieve()
                        .body(new ParameterizedTypeReference<>() { });
                if (payments == null || payments.isEmpty()) {
                    return Optional.empty();
                }
                return payments.stream()
                        .filter(p -> !"FAILED".equalsIgnoreCase(p.status()))
                        .findFirst();
            }
            return Optional.empty();
        } catch (Exception ex) {
            log.debug("Payment resolution fallback for payment={} reservation={}: {}",
                    paymentId, reservationId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public PaymentSnapshot capturePayment(
            Long paymentId, BigDecimal amount, String idempotencyKey, String traceId) {
        return paymentClient.post()
                .uri("/payments/{id}/capture", paymentId)
                .header("Idempotency-Key", idempotencyKey)
                .header("X-Trace-Id", traceId != null ? traceId : "")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amount))
                .retrieve()
                .body(PaymentSnapshot.class);
    }

    @Override
    public PaymentSnapshot refundPayment(
            Long paymentId, BigDecimal amount, String reason, String idempotencyKey, String traceId) {
        return paymentClient.post()
                .uri("/payments/{id}/refund", paymentId)
                .header("Idempotency-Key", idempotencyKey)
                .header("X-Trace-Id", traceId != null ? traceId : "")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("amount", amount, "reason", reason != null ? reason : "Unused deposit release"))
                .retrieve()
                .body(PaymentSnapshot.class);
    }
}
