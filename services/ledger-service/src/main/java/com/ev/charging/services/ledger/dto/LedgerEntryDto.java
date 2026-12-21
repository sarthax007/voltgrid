package com.ev.charging.services.ledger.dto;

import com.ev.charging.services.ledger.model.LedgerEntry;

import java.math.BigDecimal;
import java.time.Instant;

public record LedgerEntryDto(
        Long id,
        String txnId,
        Long accountId,
        BigDecimal debit,
        BigDecimal credit,
        String description,
        String referenceId,
        String referenceType,
        String reversalOfTxnId,
        Instant createdAt) {

    public static LedgerEntryDto from(LedgerEntry e) {
        return new LedgerEntryDto(
                e.getId(),
                e.getTxnId(),
                e.getAccountId(),
                e.getDebit(),
                e.getCredit(),
                e.getDescription(),
                e.getReferenceId(),
                e.getReferenceType(),
                e.getReversalOfTxnId(),
                e.getCreatedAt());
    }
}
