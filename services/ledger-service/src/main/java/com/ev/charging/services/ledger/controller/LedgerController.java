package com.ev.charging.services.ledger.controller;

import com.ev.charging.services.ledger.dto.AccountBalanceDto;
import com.ev.charging.services.ledger.dto.LedgerEntryDto;
import com.ev.charging.services.ledger.dto.PostTransactionRequest;
import com.ev.charging.services.ledger.model.Account.AccountType;
import com.ev.charging.services.ledger.service.LedgerIntegrityChecker;
import com.ev.charging.services.ledger.service.LedgerIntegrityChecker.LedgerIntegrityReport;
import com.ev.charging.services.ledger.service.LedgerJournalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/ledger", "/v1/ledger"})
@RequiredArgsConstructor
public class LedgerController {

    private final LedgerJournalService journalService;
    private final LedgerIntegrityChecker integrityChecker;

    @PostMapping("/transactions")
    public ResponseEntity<List<LedgerEntryDto>> postTransaction(
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody PostTransactionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(journalService.postBalancedTransaction(request, traceId));
    }

    @PostMapping("/transactions/{txnId}/reverse")
    public ResponseEntity<List<LedgerEntryDto>> reverseTransaction(
            @PathVariable String txnId,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestParam(defaultValue = "Manual adjustment") String reason) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(journalService.reverseTransaction(txnId, reason, traceId));
    }

    @GetMapping("/accounts/{accountId}/balance")
    public AccountBalanceDto getAccountBalance(@PathVariable Long accountId) {
        return journalService.getAccountBalance(accountId);
    }

    @GetMapping("/accounts/lookup/balance")
    public AccountBalanceDto lookupBalance(
            @RequestParam AccountType accountType,
            @RequestParam String ownerId) {
        return journalService.getAccountBalanceByTypeAndOwner(accountType, ownerId);
    }

    @GetMapping("/entries")
    public List<LedgerEntryDto> getEntries(
            @RequestParam(required = false) String referenceId,
            @RequestParam(required = false) String txnId,
            @RequestParam(required = false) Long accountId) {
        return journalService.queryEntries(referenceId, txnId, accountId);
    }

    @GetMapping("/integrity/check")
    public LedgerIntegrityReport checkIntegrity() {
        return integrityChecker.verifyIntegrity();
    }
}
