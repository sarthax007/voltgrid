package com.ev.charging.services.settlement.service;

import com.ev.charging.services.settlement.client.SettlementDownstreamClients;
import com.ev.charging.services.settlement.dto.PayoutDto;
import com.ev.charging.services.settlement.dto.RunSettlementRequest;
import com.ev.charging.services.settlement.model.Payout;
import com.ev.charging.services.settlement.model.Payout.PayoutStatus;
import com.ev.charging.services.settlement.model.PayoutItem;
import com.ev.charging.services.settlement.model.SettledSession;
import com.ev.charging.services.settlement.model.SettlementOutboxEvent;
import com.ev.charging.services.settlement.repository.PayoutItemRepository;
import com.ev.charging.services.settlement.repository.PayoutRepository;
import com.ev.charging.services.settlement.repository.SettledSessionRepository;
import com.ev.charging.services.settlement.repository.SettlementOutboxEventRepository;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.SettlementPayoutCompletedEvent;
import com.ev.charging.shared.kafka.events.SettlementReadyEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Aggregates unpaid operator net payables per period into idempotent {@link Payout} batches,
 * links each payout to its sessions and ledger journal transaction, and emits Kafka events via outbox.
 */
@Slf4j
@Service
public class SettlementBatchService {

    private final SettledSessionRepository settledSessionRepository;
    private final PayoutRepository payoutRepository;
    private final PayoutItemRepository payoutItemRepository;
    private final SettlementOutboxEventRepository outboxEventRepository;
    private final SettlementDownstreamClients downstreamClients;
    private final ObjectMapper objectMapper;
    private final Counter payoutsCompletedCounter;

    public SettlementBatchService(
            SettledSessionRepository settledSessionRepository,
            PayoutRepository payoutRepository,
            PayoutItemRepository payoutItemRepository,
            SettlementOutboxEventRepository outboxEventRepository,
            SettlementDownstreamClients downstreamClients,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.settledSessionRepository = settledSessionRepository;
        this.payoutRepository = payoutRepository;
        this.payoutItemRepository = payoutItemRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.downstreamClients = downstreamClients;
        this.objectMapper = objectMapper;
        this.payoutsCompletedCounter = Counter.builder("voltgrid_settlement_payouts_completed_total")
                .register(meterRegistry);
    }

    @Transactional
    public List<PayoutDto> runSettlementForPeriod(RunSettlementRequest request, String rawTraceId) {
        String traceId = (rawTraceId == null || rawTraceId.isBlank())
                ? UUID.randomUUID().toString()
                : rawTraceId.trim();

        if (request.periodEnd().isBefore(request.periodStart())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "periodEnd must be on or after periodStart");
        }

        List<SettledSession> unpaid = settledSessionRepository.findUnpaidInPeriod(
                request.periodStart(), request.periodEnd(), request.operatorId());
        if (unpaid.isEmpty()) {
            return payoutRepository.findAll().stream()
                    .filter(p -> !p.getPeriodStart().isBefore(request.periodStart())
                            && !p.getPeriodEnd().isAfter(request.periodEnd()))
                    .filter(p -> request.operatorId() == null || request.operatorId().equals(p.getOperatorId()))
                    .map(PayoutDto::from)
                    .toList();
        }

        Map<Long, List<SettledSession>> byOperator = unpaid.stream()
                .collect(Collectors.groupingBy(
                        SettledSession::getOperatorId, LinkedHashMap::new, Collectors.toList()));

        List<PayoutDto> results = new ArrayList<>();
        for (Map.Entry<Long, List<SettledSession>> entry : byOperator.entrySet()) {
            Long operatorId = entry.getKey();
            List<SettledSession> sessions = entry.getValue();
            String idemKey = buildIdempotencyKey(operatorId, request.periodStart(), request.periodEnd());

            Optional<Payout> existing = payoutRepository.findByIdempotencyKey(idemKey);
            if (existing.isPresent()) {
                results.add(PayoutDto.from(existing.get()));
                continue;
            }

            BigDecimal totalAmount = sessions.stream()
                    .map(SettledSession::getOperatorNetAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add)
                    .setScale(2, RoundingMode.HALF_UP);
            String currency = sessions.getFirst().getCurrency();
            List<Long> sessionIds = sessions.stream().map(SettledSession::getSessionId).toList();
            String joinedIds = sessionIds.stream().map(String::valueOf).collect(Collectors.joining(","));

            Payout payout = new Payout();
            payout.setOperatorId(operatorId);
            payout.setPeriodStart(request.periodStart());
            payout.setPeriodEnd(request.periodEnd());
            payout.setAmount(totalAmount);
            payout.setCurrency(currency);
            payout.setStatus(PayoutStatus.PROCESSING);
            payout.setIdempotencyKey(idemKey);
            payout.setSessionIds(joinedIds);
            payout.setSessionCount(sessions.size());
            payout.setCreatedAt(Instant.now());
            payout.setUpdatedAt(Instant.now());
            payout = payoutRepository.saveAndFlush(payout);

            String ledgerTxnId = "PAYOUT-" + payout.getId();
            try {
                downstreamClients.postOperatorPayoutLedger(
                        ledgerTxnId, payout.getId(), operatorId, totalAmount, currency, traceId);
                payout.setLedgerTxnId(ledgerTxnId);
                payout.setStatus(PayoutStatus.PAID);
                payout.setUpdatedAt(Instant.now());
                payout = payoutRepository.saveAndFlush(payout);

                for (SettledSession s : sessions) {
                    PayoutItem item = new PayoutItem();
                    item.setPayoutId(payout.getId());
                    item.setOperatorId(operatorId);
                    item.setSessionId(s.getSessionId());
                    item.setInvoiceId(s.getInvoiceId());
                    item.setAmount(s.getOperatorNetAmount().setScale(2, RoundingMode.HALF_UP));
                    item.setLedgerTxnId(ledgerTxnId);
                    payoutItemRepository.save(item);
                }

                saveOutbox(
                        operatorId.toString(),
                        KafkaTopics.SETTLEMENT_READY,
                        traceId,
                        new SettlementReadyEvent(
                                payout.getId(), operatorId, totalAmount.doubleValue(), currency));
                saveOutbox(
                        operatorId.toString(),
                        KafkaTopics.SETTLEMENT_PAYOUT_COMPLETED,
                        traceId,
                        new SettlementPayoutCompletedEvent(
                                payout.getId(),
                                operatorId,
                                totalAmount.doubleValue(),
                                currency,
                                payout.getStatus().name(),
                                ledgerTxnId,
                                sessionIds,
                                payout.getUpdatedAt()));
                payoutsCompletedCounter.increment();
            } catch (Exception ex) {
                log.error("Failed posting payout={} to ledger: {}", payout.getId(), ex.getMessage());
                payout.setStatus(PayoutStatus.FAILED);
                payout.setFailureReason(ex.getMessage());
                payout.setUpdatedAt(Instant.now());
                payout = payoutRepository.saveAndFlush(payout);
            }

            results.add(PayoutDto.from(payout));
        }
        return results;
    }

    @Transactional(readOnly = true)
    public List<PayoutDto> listPayouts(Long operatorId) {
        List<Payout> rows = operatorId != null
                ? payoutRepository.findByOperatorId(operatorId)
                : payoutRepository.findAll();
        return rows.stream().map(PayoutDto::from).toList();
    }

    private void saveOutbox(String aggregateId, String topic, String traceId, Object payload) {
        EventEnvelope envelope = EventEnvelope.of(topic, traceId, "settlement-service", payload);
        SettlementOutboxEvent row = new SettlementOutboxEvent();
        row.setAggregateId(aggregateId);
        row.setTraceId(traceId);
        row.setTopic(topic);
        try {
            row.setPayload(objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize settlement outbox envelope", ex);
        }
        row.setStatus("PENDING");
        outboxEventRepository.save(row);
    }

    private static String buildIdempotencyKey(Long operatorId, Instant start, Instant end) {
        return "settle-" + operatorId + "-" + start.toEpochMilli() + "-" + end.toEpochMilli();
    }
}
