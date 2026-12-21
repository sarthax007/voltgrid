package com.ev.charging.services.ledger.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PreRemove;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Append-only double-entry ledger record.
 * Exposes no setters, no update path, and no delete path.
 */
@Entity
@Immutable
@Table(name = "ledger_entries", schema = "ledger_schema")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "txn_id", nullable = false, updatable = false)
    private String txnId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private Long accountId;

    @Column(nullable = false, updatable = false, precision = 14, scale = 4)
    private BigDecimal debit;

    @Column(nullable = false, updatable = false, precision = 14, scale = 4)
    private BigDecimal credit;

    @Column(updatable = false)
    private String description;

    @Column(name = "reference_id", updatable = false)
    private String referenceId;

    @Column(name = "reference_type", updatable = false)
    private String referenceType;

    @Column(name = "reversal_of_txn_id", updatable = false)
    private String reversalOfTxnId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    private LedgerEntry(
            String txnId,
            Long accountId,
            BigDecimal debit,
            BigDecimal credit,
            String description,
            String referenceId,
            String referenceType,
            String reversalOfTxnId) {
        this.txnId = txnId;
        this.accountId = accountId;
        this.debit = debit;
        this.credit = credit;
        this.description = description;
        this.referenceId = referenceId;
        this.referenceType = referenceType;
        this.reversalOfTxnId = reversalOfTxnId;
        this.createdAt = Instant.now();
    }

    public static LedgerEntry debit(String txnId, Long accountId, BigDecimal amount, String description) {
        return new LedgerEntry(txnId, accountId, amount, BigDecimal.ZERO, description, null, null, null);
    }

    public static LedgerEntry credit(String txnId, Long accountId, BigDecimal amount, String description) {
        return new LedgerEntry(txnId, accountId, BigDecimal.ZERO, amount, description, null, null, null);
    }

    public static LedgerEntry debit(
            String txnId,
            Long accountId,
            BigDecimal amount,
            String description,
            String referenceId,
            String referenceType,
            String reversalOfTxnId) {
        return new LedgerEntry(
                txnId, accountId, amount, BigDecimal.ZERO, description, referenceId, referenceType, reversalOfTxnId);
    }

    public static LedgerEntry credit(
            String txnId,
            Long accountId,
            BigDecimal amount,
            String description,
            String referenceId,
            String referenceType,
            String reversalOfTxnId) {
        return new LedgerEntry(
                txnId, accountId, BigDecimal.ZERO, amount, description, referenceId, referenceType, reversalOfTxnId);
    }

    @PreUpdate
    private void onUpdateForbidden() {
        throw new UnsupportedOperationException("ledger_entries is insert-only; updates are forbidden");
    }

    @PreRemove
    private void onDeleteForbidden() {
        throw new UnsupportedOperationException("ledger_entries is insert-only; deletes are forbidden");
    }
}
