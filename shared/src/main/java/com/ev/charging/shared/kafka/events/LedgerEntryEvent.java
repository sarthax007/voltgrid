package com.ev.charging.shared.kafka.events;

public record LedgerEntryEvent(
        String txnId,
        Long accountId,
        Double debit,
        Double credit) {
}
