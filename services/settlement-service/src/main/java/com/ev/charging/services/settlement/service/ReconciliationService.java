package com.ev.charging.services.settlement.service;

import com.ev.charging.services.settlement.client.SettlementDownstreamClients;
import com.ev.charging.services.settlement.client.SettlementDownstreamClients.PaymentState;
import com.ev.charging.services.settlement.client.SettlementDownstreamClients.ReservationState;
import com.ev.charging.services.settlement.config.SettlementProperties;
import com.ev.charging.services.settlement.dto.ReconciliationRequest;
import com.ev.charging.services.settlement.dto.ReconciliationRequest.InvoiceCheckItem;
import com.ev.charging.services.settlement.dto.ReconciliationRequest.PaymentCheckItem;
import com.ev.charging.services.settlement.dto.ReconciliationRequest.ReservationCheckItem;
import com.ev.charging.services.settlement.dto.ReconciliationRunDto;
import com.ev.charging.services.settlement.model.Payout;
import com.ev.charging.services.settlement.model.Payout.PayoutStatus;
import com.ev.charging.services.settlement.model.ReconciliationDiscrepancy;
import com.ev.charging.services.settlement.model.ReconciliationRun;
import com.ev.charging.services.settlement.model.SettledSession;
import com.ev.charging.services.settlement.repository.PayoutRepository;
import com.ev.charging.services.settlement.repository.ReconciliationDiscrepancyRepository;
import com.ev.charging.services.settlement.repository.ReconciliationRunRepository;
import com.ev.charging.services.settlement.repository.SettledSessionRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * ShedLock-protected automated reconciliation engine comparing captured payments,
 * confirmed reservations, billed invoices, settled sessions, and ledger totals.
 */
@Slf4j
@Service
public class ReconciliationService {

    public static final String TYPE_CAPTURED_PAYMENT_NO_RESERVATION_UPDATE = "CAPTURED_PAYMENT_NO_RESERVATION_UPDATE";
    public static final String TYPE_CONFIRMED_RESERVATION_NO_PAYMENT = "CONFIRMED_RESERVATION_NO_PAYMENT";
    public static final String TYPE_INVOICE_LEDGER_MISMATCH = "INVOICE_LEDGER_MISMATCH";
    public static final String TYPE_PAYOUT_LEDGER_MISMATCH = "PAYOUT_LEDGER_MISMATCH";

    private final ReconciliationRunRepository runRepository;
    private final ReconciliationDiscrepancyRepository discrepancyRepository;
    private final SettledSessionRepository settledSessionRepository;
    private final PayoutRepository payoutRepository;
    private final SettlementDownstreamClients downstreamClients;
    private final SettlementProperties properties;
    private final Counter discrepancyCounter;
    private final AtomicInteger alertActiveGauge = new AtomicInteger(0);

    public ReconciliationService(
            ReconciliationRunRepository runRepository,
            ReconciliationDiscrepancyRepository discrepancyRepository,
            SettledSessionRepository settledSessionRepository,
            PayoutRepository payoutRepository,
            SettlementDownstreamClients downstreamClients,
            SettlementProperties properties,
            MeterRegistry meterRegistry) {
        this.runRepository = runRepository;
        this.discrepancyRepository = discrepancyRepository;
        this.settledSessionRepository = settledSessionRepository;
        this.payoutRepository = payoutRepository;
        this.downstreamClients = downstreamClients;
        this.properties = properties;
        this.discrepancyCounter = Counter.builder("voltgrid_reconciliation_discrepancies_total")
                .register(meterRegistry);
        Gauge.builder("voltgrid_reconciliation_alert_active", alertActiveGauge, AtomicInteger::get)
                .register(meterRegistry);
    }

    @Scheduled(
            initialDelayString = "${settlement.scheduler.initial-delay-ms:500}",
            fixedDelayString = "${settlement.scheduler.reconciliation-poll-ms:60000}")
    @SchedulerLock(
            name = "settlement_reconciliation_job",
            lockAtLeastFor = "${settlement.scheduler.lock-at-least:PT2S}",
            lockAtMostFor = "PT2M")
    public void scheduledReconciliation() {
        if (!properties.getScheduler().isEnabled()) {
            return;
        }
        runReconciliation(new ReconciliationRequest(List.of(), List.of(), List.of(), null), null);
    }

    @Transactional
    public ReconciliationRunDto runReconciliation(ReconciliationRequest request, String rawTraceId) {
        String traceId = (rawTraceId == null || rawTraceId.isBlank())
                ? UUID.randomUUID().toString()
                : rawTraceId.trim();

        boolean autoRepair = request != null && request.autoRepair() != null
                ? request.autoRepair()
                : properties.getReconciliation().isAutoRepair();

        List<PaymentCheckItem> payments = request != null && request.payments() != null
                ? request.payments() : List.of();
        List<ReservationCheckItem> reservations = request != null && request.reservations() != null
                ? request.reservations() : List.of();
        List<InvoiceCheckItem> invoices = request != null && request.invoices() != null
                ? request.invoices() : List.of();

        List<ReconciliationDiscrepancy> pendingDiscrepancies = new ArrayList<>();
        int repairedCount = 0;

        // 1. Captured payment with no reservation update -> flag & optionally auto-repair
        for (PaymentCheckItem pay : payments) {
            if ("CAPTURED".equalsIgnoreCase(pay.status()) && pay.reservationId() != null) {
                Optional<ReservationState> res = downstreamClients.fetchReservation(pay.reservationId());
                if (res.isPresent() && "PENDING_PAYMENT".equalsIgnoreCase(res.get().status())) {
                    boolean repaired = false;
                    String notes = "Captured payment " + pay.paymentId()
                            + " found while reservation still PENDING_PAYMENT";
                    if (autoRepair) {
                        repaired = downstreamClients.repairReservationToConfirmed(
                                pay.reservationId(), notes, traceId);
                        if (repaired) {
                            repairedCount++;
                        }
                    }
                    pendingDiscrepancies.add(discrepancy(
                            TYPE_CAPTURED_PAYMENT_NO_RESERVATION_UPDATE,
                            "reservation:" + pay.reservationId(),
                            "CONFIRMED",
                            res.get().status(),
                            repaired,
                            notes));
                }
            }
        }

        // 2. Confirmed/in-progress/completed reservation with no payment
        for (ReservationCheckItem res : reservations) {
            boolean requiresPayment = "CONFIRMED".equalsIgnoreCase(res.status())
                    || "IN_PROGRESS".equalsIgnoreCase(res.status())
                    || "COMPLETED".equalsIgnoreCase(res.status());
            if (requiresPayment) {
                Optional<PaymentState> pay = downstreamClients.fetchPaymentForReservation(res.reservationId());
                if (pay.isEmpty() || "FAILED".equalsIgnoreCase(pay.get().status())) {
                    String actual = pay.map(PaymentState::status).orElse("MISSING_PAYMENT");
                    pendingDiscrepancies.add(discrepancy(
                            TYPE_CONFIRMED_RESERVATION_NO_PAYMENT,
                            "reservation:" + res.reservationId(),
                            "AUTHORIZED_OR_CAPTURED",
                            actual,
                            false,
                            "Confirmed reservation " + res.reservationId() + " has no valid payment"));
                }
            }
        }

        // 3. Billed invoices & settled sessions vs ledger journal totals
        int checkedInvoices = invoices.size();
        for (InvoiceCheckItem inv : invoices) {
            String txnId = "SETTLE-SESS-" + inv.sessionId();
            Optional<BigDecimal> ledgerTotal = downstreamClients.fetchLedgerPostedTotalForTxn(txnId);
            BigDecimal expected = inv.totalAmount().setScale(2, RoundingMode.HALF_UP);
            if (ledgerTotal.isEmpty() || ledgerTotal.get().setScale(2, RoundingMode.HALF_UP).compareTo(expected) != 0) {
                pendingDiscrepancies.add(discrepancy(
                        TYPE_INVOICE_LEDGER_MISMATCH,
                        "session:" + inv.sessionId(),
                        expected.toPlainString(),
                        ledgerTotal.map(v -> v.setScale(2, RoundingMode.HALF_UP).toPlainString()).orElse("MISSING"),
                        false,
                        "Invoice total does not match ledger transaction " + txnId));
            }
        }

        List<SettledSession> settledSessions = settledSessionRepository.findAll();
        checkedInvoices += settledSessions.size();
        for (SettledSession s : settledSessions) {
            if (s.getCapturedAmount().compareTo(BigDecimal.ZERO) > 0) {
                String txnId = "SETTLE-SESS-" + s.getSessionId();
                Optional<BigDecimal> ledgerTotal = downstreamClients.fetchLedgerPostedTotalForTxn(txnId);
                BigDecimal expected = s.getCapturedAmount().setScale(2, RoundingMode.HALF_UP);
                if (ledgerTotal.isEmpty()
                        || ledgerTotal.get().setScale(2, RoundingMode.HALF_UP).compareTo(expected) != 0) {
                    pendingDiscrepancies.add(discrepancy(
                            TYPE_INVOICE_LEDGER_MISMATCH,
                            "settled_session:" + s.getSessionId(),
                            expected.toPlainString(),
                            ledgerTotal.map(v -> v.setScale(2, RoundingMode.HALF_UP).toPlainString())
                                    .orElse("MISSING"),
                            false,
                            "Settled session total missing/mismatched in ledger " + txnId));
                }
            }
        }

        // 4. Paid payouts vs ledger payout transactions
        for (Payout payout : payoutRepository.findAll()) {
            if (payout.getStatus() == PayoutStatus.PAID && payout.getLedgerTxnId() != null) {
                Optional<BigDecimal> ledgerTotal = downstreamClients.fetchLedgerPostedTotalForTxn(
                        payout.getLedgerTxnId());
                BigDecimal expected = payout.getAmount().setScale(2, RoundingMode.HALF_UP);
                if (ledgerTotal.isEmpty()
                        || ledgerTotal.get().setScale(2, RoundingMode.HALF_UP).compareTo(expected) != 0) {
                    pendingDiscrepancies.add(discrepancy(
                            TYPE_PAYOUT_LEDGER_MISMATCH,
                            "payout:" + payout.getId(),
                            expected.toPlainString(),
                            ledgerTotal.map(v -> v.setScale(2, RoundingMode.HALF_UP).toPlainString())
                                    .orElse("MISSING"),
                            false,
                            "Paid payout missing balanced ledger entry " + payout.getLedgerTxnId()));
                }
            }
        }

        int count = pendingDiscrepancies.size();
        boolean alert = count >= properties.getReconciliation().getAlertThreshold();
        alertActiveGauge.set(alert ? 1 : 0);
        if (count > 0) {
            discrepancyCounter.increment(count);
        }
        if (alert) {
            log.error("RECONCILIATION ALERT: {} discrepancies detected (repaired={})", count, repairedCount);
        }

        ReconciliationRun run = new ReconciliationRun();
        run.setRanAt(Instant.now());
        run.setPaymentsChecked(payments.size());
        run.setReservationsChecked(reservations.size());
        run.setInvoicesChecked(checkedInvoices);
        run.setDiscrepancyCount(count);
        run.setRepairedCount(repairedCount);
        run.setAlertTriggered(alert);
        run.setStatus(count == 0 ? "CLEAN" : (alert ? "ALERT_RAISED" : "DISCREPANCIES_FOUND"));
        run = runRepository.saveAndFlush(run);

        for (ReconciliationDiscrepancy d : pendingDiscrepancies) {
            d.setRunId(run.getId());
        }
        List<ReconciliationDiscrepancy> savedDiscrepancies = discrepancyRepository.saveAll(pendingDiscrepancies);
        return ReconciliationRunDto.from(run, savedDiscrepancies);
    }

    @Transactional(readOnly = true)
    public List<ReconciliationRunDto> getRecentRuns() {
        return runRepository.findTop20ByOrderByRanAtDesc().stream()
                .map(run -> ReconciliationRunDto.from(run, discrepancyRepository.findByRunIdOrderByIdAsc(run.getId())))
                .toList();
    }

    private static ReconciliationDiscrepancy discrepancy(
            String type,
            String entityRef,
            String expected,
            String actual,
            boolean autoRepaired,
            String notes) {
        ReconciliationDiscrepancy d = new ReconciliationDiscrepancy();
        d.setDiscrepancyType(type);
        d.setEntityRef(entityRef);
        d.setExpectedValue(expected);
        d.setActualValue(actual);
        d.setAutoRepaired(autoRepaired);
        d.setResolutionNotes(notes);
        return d;
    }
}
