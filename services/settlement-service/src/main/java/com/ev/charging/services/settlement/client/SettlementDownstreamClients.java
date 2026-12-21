package com.ev.charging.services.settlement.client;

import java.math.BigDecimal;
import java.util.Optional;

public interface SettlementDownstreamClients {

    String postOperatorPayoutLedger(
            String txnId,
            Long payoutId,
            Long operatorId,
            BigDecimal amount,
            String currency,
            String traceId);

    Optional<BigDecimal> fetchLedgerPostedTotalForTxn(String txnId);

    Optional<ReservationState> fetchReservation(Long reservationId);

    boolean repairReservationToConfirmed(Long reservationId, String reason, String traceId);

    Optional<PaymentState> fetchPaymentForReservation(Long reservationId);

    record ReservationState(Long reservationId, String status, Long paymentId) {
    }

    record PaymentState(Long paymentId, Long reservationId, String status, BigDecimal capturedAmount) {
    }
}
