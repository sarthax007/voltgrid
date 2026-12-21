package com.ev.charging.shared.kafka.events;

public record BillingInvoiceEvent(
        Long invoiceId,
        Long sessionId,
        String userId,
        Double totalAmount,
        String currency) {
}
