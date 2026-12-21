package com.ev.charging.services.settlement.dto;

import com.ev.charging.services.settlement.model.Payout;
import com.ev.charging.services.settlement.model.Payout.PayoutStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

public record PayoutDto(
        Long payoutId,
        Long operatorId,
        Instant periodStart,
        Instant periodEnd,
        BigDecimal amount,
        String currency,
        PayoutStatus status,
        String idempotencyKey,
        String ledgerTxnId,
        int sessionCount,
        List<Long> sessionIds,
        String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    public static PayoutDto from(Payout p) {
        List<Long> parsedSessions = (p.getSessionIds() == null || p.getSessionIds().isBlank())
                ? List.of()
                : Arrays.stream(p.getSessionIds().split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .map(Long::parseLong)
                        .toList();
        return new PayoutDto(
                p.getId(),
                p.getOperatorId(),
                p.getPeriodStart(),
                p.getPeriodEnd(),
                p.getAmount(),
                p.getCurrency(),
                p.getStatus(),
                p.getIdempotencyKey(),
                p.getLedgerTxnId(),
                p.getSessionCount(),
                parsedSessions,
                p.getFailureReason(),
                p.getCreatedAt(),
                p.getUpdatedAt());
    }
}
