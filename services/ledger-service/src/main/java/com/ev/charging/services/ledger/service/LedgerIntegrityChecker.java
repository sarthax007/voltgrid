package com.ev.charging.services.ledger.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Scheduled and on-demand double-entry ledger integrity verifier:
 * detects any transaction whose debits != credits or any global ledger imbalance,
 * records an alert, and updates Prometheus metrics.
 */
@Slf4j
@Component
public class LedgerIntegrityChecker {

    private final JdbcTemplate jdbcTemplate;
    private final Counter imbalanceDetectedCounter;
    private final AtomicInteger lastImbalancedCount = new AtomicInteger(0);

    @Value("${ledger.scheduler.enabled:false}")
    private boolean schedulerEnabled;

    public LedgerIntegrityChecker(JdbcTemplate jdbcTemplate, MeterRegistry meterRegistry) {
        this.jdbcTemplate = jdbcTemplate;
        this.imbalanceDetectedCounter = Counter.builder("voltgrid_ledger_imbalance_detected_total")
                .register(meterRegistry);
        Gauge.builder("voltgrid_ledger_imbalanced_transactions", lastImbalancedCount, AtomicInteger::get)
                .register(meterRegistry);
    }

    @Scheduled(
            initialDelayString = "${ledger.scheduler.initial-delay-ms:500}",
            fixedDelayString = "${ledger.scheduler.integrity-poll-ms:60000}")
    @SchedulerLock(
            name = "ledger_integrity_check",
            lockAtLeastFor = "${ledger.scheduler.lock-at-least:PT2S}",
            lockAtMostFor = "PT2M")
    public void scheduledCheck() {
        if (!schedulerEnabled) {
            return;
        }
        verifyIntegrity();
    }

    public LedgerIntegrityReport verifyIntegrity() {
        List<String> imbalancedTxns = jdbcTemplate.queryForList(
                "SELECT txn_id FROM ledger_schema.ledger_entries "
                        + "GROUP BY txn_id HAVING SUM(debit) <> SUM(credit)",
                String.class);

        BigDecimal globalDelta = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(debit) - SUM(credit), 0.0000) FROM ledger_schema.ledger_entries",
                BigDecimal.class);
        if (globalDelta == null) {
            globalDelta = BigDecimal.ZERO;
        }

        int count = imbalancedTxns.size();
        lastImbalancedCount.set(count);
        boolean balanced = count == 0 && globalDelta.compareTo(BigDecimal.ZERO) == 0;

        if (!balanced) {
            imbalanceDetectedCounter.increment();
            String details = "Imbalanced txns=" + imbalancedTxns + ", globalDelta=" + globalDelta;
            log.error("LEDGER IMBALANCE DETECTED: {}", details);
            jdbcTemplate.update(
                    "INSERT INTO ledger_schema.ledger_imbalance_alerts "
                            + "(imbalanced_txn_count, global_net_delta, details) VALUES (?, ?, ?)",
                    count, globalDelta, details.length() > 990 ? details.substring(0, 990) : details);
        }

        return new LedgerIntegrityReport(balanced, count, globalDelta, imbalancedTxns, Instant.now());
    }

    public record LedgerIntegrityReport(
            boolean balanced,
            int imbalancedTransactionCount,
            BigDecimal globalNetDelta,
            List<String> imbalancedTxnIds,
            Instant checkedAt) {
    }
}
