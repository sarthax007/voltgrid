package com.ev.charging.shared.kafka.events;

public record SettlementReadyEvent(
        Long payoutId,
        Long operatorId,
        Double amount,
        String status) {
}
