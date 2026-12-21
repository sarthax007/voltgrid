package com.ev.charging.services.ledger.service;

import com.ev.charging.services.ledger.dto.AccountBalanceDto;
import com.ev.charging.services.ledger.dto.LedgerEntryDto;
import com.ev.charging.services.ledger.dto.PostTransactionRequest;
import com.ev.charging.services.ledger.dto.PostTransactionRequest.EntryLine;
import com.ev.charging.services.ledger.dto.PostTransactionRequest.Side;
import com.ev.charging.services.ledger.model.Account;
import com.ev.charging.services.ledger.model.Account.AccountType;
import com.ev.charging.services.ledger.model.LedgerEntry;
import com.ev.charging.services.ledger.model.LedgerOutboxEvent;
import com.ev.charging.services.ledger.repository.AccountRepository;
import com.ev.charging.services.ledger.repository.LedgerEntryRepository;
import com.ev.charging.services.ledger.repository.LedgerOutboxEventRepository;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.LedgerEntryEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Append-only double-entry ledger engine guaranteeing {@code SUM(debits) == SUM(credits)}
 * for every transaction ID and implementing corrections strictly through reversing entries.
 */
@Service
public class LedgerJournalService {

    private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    private final AccountRepository accountRepository;
    private final LedgerEntryRepository entryRepository;
    private final LedgerOutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Counter postedTransactionsCounter;
    private final Counter reversedTransactionsCounter;

    public LedgerJournalService(
            AccountRepository accountRepository,
            LedgerEntryRepository entryRepository,
            LedgerOutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.accountRepository = accountRepository;
        this.entryRepository = entryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.postedTransactionsCounter = Counter.builder("voltgrid_ledger_transactions_posted_total")
                .register(meterRegistry);
        this.reversedTransactionsCounter = Counter.builder("voltgrid_ledger_transactions_reversed_total")
                .register(meterRegistry);
    }

    @Transactional
    public List<LedgerEntryDto> postBalancedTransaction(PostTransactionRequest request, String rawTraceId) {
        String traceId = (rawTraceId == null || rawTraceId.isBlank())
                ? UUID.randomUUID().toString()
                : rawTraceId.trim();

        List<LedgerEntry> existing = entryRepository.findByTxnId(request.txnId());
        if (!existing.isEmpty()) {
            return existing.stream().map(LedgerEntryDto::from).toList();
        }

        if (request.entries() == null || request.entries().size() < 2) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Double-entry transaction requires at least two legs");
        }

        BigDecimal totalDebits = BigDecimal.ZERO.setScale(2, ROUNDING);
        BigDecimal totalCredits = BigDecimal.ZERO.setScale(2, ROUNDING);

        for (EntryLine line : request.entries()) {
            BigDecimal amt = line.amount().setScale(2, ROUNDING);
            if (amt.compareTo(BigDecimal.ZERO) <= 0) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY, "Entry amount must be positive");
            }
            if (line.side() == Side.DEBIT) {
                totalDebits = totalDebits.add(amt);
            } else {
                totalCredits = totalCredits.add(amt);
            }
        }

        if (totalDebits.compareTo(totalCredits) != 0) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Unbalanced ledger transaction " + request.txnId()
                            + ": debits=" + totalDebits + ", credits=" + totalCredits);
        }

        String currency = (request.currency() != null && !request.currency().isBlank())
                ? request.currency().trim()
                : "INR";

        List<LedgerEntry> saved = new ArrayList<>(request.entries().size());
        for (EntryLine line : request.entries()) {
            Account account = getOrCreateAccount(line.accountType(), line.ownerId(), currency);
            BigDecimal amt = line.amount().setScale(4, ROUNDING);
            LedgerEntry entry = line.side() == Side.DEBIT
                    ? LedgerEntry.debit(
                            request.txnId(), account.getId(), amt, line.description(),
                            request.referenceId(), request.referenceType(), null)
                    : LedgerEntry.credit(
                            request.txnId(), account.getId(), amt, line.description(),
                            request.referenceId(), request.referenceType(), null);
            saved.add(entryRepository.save(entry));
        }

        saveOutboxEvents(saved, traceId);
        postedTransactionsCounter.increment();
        return saved.stream().map(LedgerEntryDto::from).toList();
    }

    @Transactional
    public List<LedgerEntryDto> reverseTransaction(String originalTxnId, String reason, String rawTraceId) {
        String traceId = (rawTraceId == null || rawTraceId.isBlank())
                ? UUID.randomUUID().toString()
                : rawTraceId.trim();

        List<LedgerEntry> existingReversal = entryRepository.findByReversalOfTxnId(originalTxnId);
        if (!existingReversal.isEmpty()) {
            return existingReversal.stream().map(LedgerEntryDto::from).toList();
        }

        List<LedgerEntry> originals = entryRepository.findByTxnId(originalTxnId);
        if (originals.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Original ledger transaction not found: " + originalTxnId);
        }

        String reversalTxnId = "REV-" + originalTxnId;
        String descPrefix = (reason != null && !reason.isBlank())
                ? "Reversal (" + reason + "): "
                : "Reversal: ";

        BigDecimal totalAmount = BigDecimal.ZERO;
        List<LedgerEntry> saved = new ArrayList<>(originals.size());
        for (LedgerEntry orig : originals) {
            LedgerEntry reversed;
            if (orig.getDebit().compareTo(BigDecimal.ZERO) > 0) {
                reversed = LedgerEntry.credit(
                        reversalTxnId, orig.getAccountId(), orig.getDebit(),
                        descPrefix + orig.getDescription(), orig.getReferenceId(),
                        orig.getReferenceType(), originalTxnId);
                totalAmount = totalAmount.add(orig.getDebit());
            } else {
                reversed = LedgerEntry.debit(
                        reversalTxnId, orig.getAccountId(), orig.getCredit(),
                        descPrefix + orig.getDescription(), orig.getReferenceId(),
                        orig.getReferenceType(), originalTxnId);
            }
            saved.add(entryRepository.save(reversed));
        }

        saveOutboxEvents(saved, traceId);
        reversedTransactionsCounter.increment();
        return saved.stream().map(LedgerEntryDto::from).toList();
    }

    @Transactional
    public Account getOrCreateAccount(AccountType accountType, String ownerId, String currency) {
        return accountRepository.findByAccountTypeAndOwnerId(accountType, ownerId)
                .orElseGet(() -> {
                    Account a = new Account();
                    a.setAccountType(accountType);
                    a.setOwnerId(ownerId);
                    a.setCurrency(currency);
                    return accountRepository.save(a);
                });
    }

    @Transactional(readOnly = true)
    public AccountBalanceDto getAccountBalance(Long accountId) {
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Ledger account not found: " + accountId));
        return computeBalance(account);
    }

    @Transactional(readOnly = true)
    public AccountBalanceDto getAccountBalanceByTypeAndOwner(AccountType accountType, String ownerId) {
        Account account = accountRepository.findByAccountTypeAndOwnerId(accountType, ownerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Ledger account not found for " + accountType + ":" + ownerId));
        return computeBalance(account);
    }

    @Transactional(readOnly = true)
    public List<LedgerEntryDto> queryEntries(String referenceId, String txnId, Long accountId) {
        if (referenceId != null && !referenceId.isBlank()) {
            return entryRepository.findByReferenceIdOrderByIdAsc(referenceId.trim()).stream()
                    .map(LedgerEntryDto::from)
                    .toList();
        }
        if (txnId != null && !txnId.isBlank()) {
            return entryRepository.findByTxnId(txnId.trim()).stream()
                    .map(LedgerEntryDto::from)
                    .toList();
        }
        if (accountId != null) {
            return entryRepository.findByAccountId(accountId).stream()
                    .map(LedgerEntryDto::from)
                    .toList();
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Provide referenceId, txnId, or accountId query parameter");
    }

    private AccountBalanceDto computeBalance(Account account) {
        List<LedgerEntry> entries = entryRepository.findByAccountId(account.getId());
        BigDecimal totalDebits = BigDecimal.ZERO.setScale(2, ROUNDING);
        BigDecimal totalCredits = BigDecimal.ZERO.setScale(2, ROUNDING);
        for (LedgerEntry entry : entries) {
            totalDebits = totalDebits.add(entry.getDebit().setScale(2, ROUNDING));
            totalCredits = totalCredits.add(entry.getCredit().setScale(2, ROUNDING));
        }
        BigDecimal net = totalCredits.subtract(totalDebits).setScale(2, ROUNDING);
        return new AccountBalanceDto(
                account.getId(),
                account.getAccountType(),
                account.getOwnerId(),
                account.getCurrency(),
                totalDebits,
                totalCredits,
                net,
                entries.size());
    }

    private void saveOutboxEvents(List<LedgerEntry> entries, String traceId) {
        for (LedgerEntry entry : entries) {
            LedgerEntryEvent payload = new LedgerEntryEvent(
                    entry.getTxnId(),
                    entry.getAccountId(),
                    entry.getDebit().doubleValue(),
                    entry.getCredit().doubleValue());
            EventEnvelope envelope = EventEnvelope.of(
                    KafkaTopics.LEDGER_ENTRY_POSTED, traceId, "ledger-service", payload);
            LedgerOutboxEvent row = new LedgerOutboxEvent();
            row.setAggregateId(entry.getTxnId());
            row.setTraceId(traceId);
            row.setTopic(KafkaTopics.LEDGER_ENTRY_POSTED);
            try {
                row.setPayload(objectMapper.writeValueAsString(envelope));
            } catch (JsonProcessingException ex) {
                throw new IllegalStateException("Failed to serialize ledger outbox envelope", ex);
            }
            row.setStatus("PENDING");
            outboxEventRepository.save(row);
        }
    }
}
