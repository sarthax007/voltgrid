package com.ev.charging.shared.kafka.events;

import java.time.Instant;
import java.util.List;

public record SettlementPayoutCompletedEvent(
        Long payoutId,
        Long operatorId,
        Double amount,
        String currency,
        String status,
        String ledgerTxnId,
        List<Long> sessionIds,
        Instant completedAt) {
}
