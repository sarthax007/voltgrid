package com.ev.charging.services.ledger.repository;

import com.ev.charging.services.ledger.model.Account;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long> {

    Optional<Account> findByAccountTypeAndOwnerId(Account.AccountType accountType, String ownerId);
}
