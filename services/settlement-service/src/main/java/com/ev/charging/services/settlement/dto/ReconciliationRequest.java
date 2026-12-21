package com.ev.charging.services.settlement.dto;

import java.math.BigDecimal;
import java.util.List;

public record ReconciliationRequest(
        List<PaymentCheckItem> payments,
        List<ReservationCheckItem> reservations,
        List<InvoiceCheckItem> invoices,
        Boolean autoRepair) {

    public record PaymentCheckItem(
            Long paymentId,
            Long reservationId,
            String status,
            BigDecimal capturedAmount) {
    }

    public record ReservationCheckItem(
            Long reservationId,
            String status,
            Long paymentId) {
    }

    public record InvoiceCheckItem(
            Long sessionId,
            BigDecimal totalAmount) {
    }
}
