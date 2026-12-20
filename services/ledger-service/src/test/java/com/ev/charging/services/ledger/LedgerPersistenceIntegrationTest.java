package com.ev.charging.services.ledger;

import com.ev.charging.services.ledger.model.Account;
import com.ev.charging.services.ledger.model.LedgerEntry;
import com.ev.charging.services.ledger.repository.AccountRepository;
import com.ev.charging.services.ledger.repository.LedgerEntryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.repository.CrudRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092"
})
class LedgerPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private LedgerEntryRepository ledgerEntryRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsAccountsAndAppendOnlyLedgerEntries() {
        Account driverAccount = new Account();
        driverAccount.setAccountType(Account.AccountType.DRIVER);
        driverAccount.setOwnerId("driver-1");
        Account savedDriver = accountRepository.save(driverAccount);

        Account operatorAccount = new Account();
        operatorAccount.setAccountType(Account.AccountType.OPERATOR);
        operatorAccount.setOwnerId("operator-1");
        Account savedOperator = accountRepository.save(operatorAccount);

        LedgerEntry debit = LedgerEntry.debit(
                "txn-1001",
                savedDriver.getId(),
                new BigDecimal("118.0000"),
                "Session payment received");
        LedgerEntry credit = LedgerEntry.credit(
                "txn-1001",
                savedOperator.getId(),
                new BigDecimal("118.0000"),
                "Operator payable");

        LedgerEntry savedDebit = ledgerEntryRepository.save(debit);
        LedgerEntry savedCredit = ledgerEntryRepository.save(credit);

        assertThat(savedDebit.getId()).isNotNull();
        assertThat(savedCredit.getId()).isNotNull();
        assertThat(ledgerEntryRepository.findByTxnId("txn-1001")).hasSize(2);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE ledger_schema.ledger_entries SET debit = 0 WHERE id = ?",
                savedDebit.getId()))
                .isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "DELETE FROM ledger_schema.ledger_entries WHERE id = ?",
                savedDebit.getId()))
                .isInstanceOf(DataAccessException.class);

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("ledger_schema");
    }

    @Test
    void ledgerEntryHasNoUpdateOrDeletePathInJavaCode() {
        assertThat(CrudRepository.class.isAssignableFrom(LedgerEntryRepository.class)).isFalse();
        assertThat(JpaRepository.class.isAssignableFrom(LedgerEntryRepository.class)).isFalse();

        List<String> forbiddenRepoMethods = Arrays.stream(LedgerEntryRepository.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("delete") || name.startsWith("remove") || name.startsWith("update"))
                .toList();
        assertThat(forbiddenRepoMethods).isEmpty();

        List<String> entitySetters = Arrays.stream(LedgerEntry.class.getMethods())
                .map(Method::getName)
                .filter(name -> name.startsWith("set"))
                .toList();
        assertThat(entitySetters).isEmpty();
    }
}
