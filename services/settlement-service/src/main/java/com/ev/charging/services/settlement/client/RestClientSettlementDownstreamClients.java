package com.ev.charging.services.settlement.client;

import com.ev.charging.services.settlement.config.SettlementProperties;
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
public class RestClientSettlementDownstreamClients implements SettlementDownstreamClients {

    private final RestClient ledgerClient;
    private final RestClient paymentClient;
    private final RestClient reservationClient;

    public RestClientSettlementDownstreamClients(SettlementProperties properties, RestClient.Builder builder) {
        this.ledgerClient = builder.clone().baseUrl(properties.getClients().getLedgerBaseUrl()).build();
        this.paymentClient = builder.clone().baseUrl(properties.getClients().getPaymentBaseUrl()).build();
        this.reservationClient = builder.clone().baseUrl(properties.getClients().getReservationBaseUrl()).build();
    }

    @Bean
    static RestClientCustomizer settlementRestClientTimeoutCustomizer(SettlementProperties properties) {
        return builder -> {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(properties.getClients().getConnectTimeoutMs());
            rf.setReadTimeout(properties.getClients().getReadTimeoutMs());
            builder.requestFactory(rf);
        };
    }

    @Override
    public String postOperatorPayoutLedger(
            String txnId,
            Long payoutId,
            Long operatorId,
            BigDecimal amount,
            String currency,
            String traceId) {
        Map<String, Object> body = Map.of(
                "txnId", txnId,
                "referenceId", "PAYOUT-" + payoutId,
                "referenceType", "OPERATOR_PAYOUT",
                "currency", currency,
                "entries", List.of(
                        Map.of(
                                "accountType", "OPERATOR_PAYABLE",
                                "ownerId", String.valueOf(operatorId),
                                "side", "DEBIT",
                                "amount", amount,
                                "description", "Operator payout settlement " + payoutId),
                        Map.of(
                                "accountType", "PAYMENT_CLEARING",
                                "ownerId", "PLATFORM",
                                "side", "CREDIT",
                                "amount", amount,
                                "description", "Bank payout clearing for operator " + operatorId)));

        ledgerClient.post()
                .uri("/ledger/transactions")
                .header("X-Trace-Id", traceId != null ? traceId : "")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
        return txnId;
    }

    @Override
    public Optional<BigDecimal> fetchLedgerPostedTotalForTxn(String txnId) {
        try {
            List<LedgerEntryRow> rows = ledgerClient.get()
                    .uri("/ledger/entries?txnId={txnId}", txnId)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() { });
            if (rows == null || rows.isEmpty()) {
                return Optional.empty();
            }
            BigDecimal sumDebits = rows.stream()
                    .map(r -> r.debit() != null ? r.debit() : BigDecimal.ZERO)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            return Optional.of(sumDebits);
        } catch (Exception ex) {
            log.debug("Ledger lookup unavailable for txnId={}: {}", txnId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<ReservationState> fetchReservation(Long reservationId) {
        try {
            ReservationPayload payload = reservationClient.get()
                    .uri("/reservations/{id}", reservationId)
                    .retrieve()
                    .body(ReservationPayload.class);
            if (payload == null) {
                return Optional.empty();
            }
            return Optional.of(new ReservationState(payload.reservationId(), payload.status(), payload.paymentId()));
        } catch (Exception ex) {
            log.debug("Reservation lookup failed for id={}: {}", reservationId, ex.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public boolean repairReservationToConfirmed(Long reservationId, String reason, String traceId) {
        try {
            reservationClient.post()
                    .uri("/reservations/{id}/transition", reservationId)
                    .header("Idempotency-Key", "reconcile-fix-" + reservationId)
                    .header("X-Trace-Id", traceId != null ? traceId : "")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of(
                            "targetStatus", "CONFIRMED",
                            "reason", reason,
                            "actor", "settlement-reconciliation"))
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception ex) {
            log.warn("Failed auto-repairing reservation={}: {}", reservationId, ex.getMessage());
            return false;
        }
    }

    @Override
    public Optional<PaymentState> fetchPaymentForReservation(Long reservationId) {
        try {
            List<PaymentPayload> payments = paymentClient.get()
                    .uri("/payments?reservationId={resId}", reservationId)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() { });
            if (payments == null || payments.isEmpty()) {
                return Optional.empty();
            }
            PaymentPayload first = payments.getFirst();
            return Optional.of(new PaymentState(
                    first.paymentId(), first.reservationId(), first.status(), first.capturedAmount()));
        } catch (Exception ex) {
            log.debug("Payment lookup failed for reservation={}: {}", reservationId, ex.getMessage());
            return Optional.empty();
        }
    }

    private record LedgerEntryRow(Long id, String txnId, BigDecimal debit, BigDecimal credit) {
    }

    private record ReservationPayload(Long reservationId, String status, Long paymentId) {
    }

    private record PaymentPayload(Long paymentId, Long reservationId, String status, BigDecimal capturedAmount) {
    }
}
