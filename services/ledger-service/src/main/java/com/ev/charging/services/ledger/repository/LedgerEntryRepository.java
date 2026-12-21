package com.ev.charging.services.ledger.repository;

import com.ev.charging.services.ledger.model.LedgerEntry;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Insert-only and read-only Spring Data repository for {@link LedgerEntry}.
 * Intentionally does not extend CrudRepository or JpaRepository so no delete or update operations exist.
 */
public interface LedgerEntryRepository extends Repository<LedgerEntry, Long> {

    LedgerEntry save(LedgerEntry entry);

    Optional<LedgerEntry> findById(Long id);

    List<LedgerEntry> findByTxnId(String txnId);

    List<LedgerEntry> findByAccountId(Long accountId);

    List<LedgerEntry> findByReferenceIdOrderByIdAsc(String referenceId);

    List<LedgerEntry> findByReversalOfTxnId(String originalTxnId);
}
