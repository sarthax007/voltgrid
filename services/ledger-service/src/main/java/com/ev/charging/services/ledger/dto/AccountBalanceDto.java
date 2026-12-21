package com.ev.charging.services.ledger.dto;

import com.ev.charging.services.ledger.model.Account.AccountType;

import java.math.BigDecimal;

public record AccountBalanceDto(
        Long accountId,
        AccountType accountType,
        String ownerId,
        String currency,
        BigDecimal totalDebits,
        BigDecimal totalCredits,
        BigDecimal netBalance,
        int entryCount) {
}
