package com.ev.charging.services.ledger.kafka;

import com.ev.charging.services.ledger.dto.PostTransactionRequest;
import com.ev.charging.services.ledger.dto.PostTransactionRequest.EntryLine;
import com.ev.charging.services.ledger.dto.PostTransactionRequest.Side;
import com.ev.charging.services.ledger.model.Account.AccountType;
import com.ev.charging.services.ledger.service.LedgerJournalService;
import com.ev.charging.shared.kafka.KafkaConsumerSupport;
import com.ev.charging.shared.kafka.KafkaConsumerSupport.InvalidEventEnvelopeException;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@RequiredArgsConstructor
public class LedgerEventConsumer {

    private final LedgerJournalService journalService;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicInteger processedCount = new AtomicInteger();

    @Value("${spring.kafka.consumer.group-id:ledger-service}")
    private String consumerGroup;

    @KafkaListener(
            topics = {KafkaTopics.BILLING_SETTLED, KafkaTopics.PAYMENT_REFUNDED},
            groupId = "${spring.kafka.consumer.group-id:ledger-service}")
    public void onFinancialEvent(ConsumerRecord<String, String> record) {
        String fallbackId = record.topic() + ":" + record.partition() + ":" + record.offset();
        EventEnvelope envelope = KafkaConsumerSupport.parseAndValidateEnvelope(
                objectMapper, record.value(), fallbackId);

        JsonNode payload = objectMapper.valueToTree(envelope.getPayload());
        if (payload == null || payload.isNull()) {
            throw new InvalidEventEnvelopeException("Ledger financial event payload is null");
        }

        if (KafkaTopics.BILLING_SETTLED.equals(record.topic())) {
            handleBillingSettled(payload, envelope);
        } else if (KafkaTopics.PAYMENT_REFUNDED.equals(record.topic())) {
            handlePaymentRefunded(payload, envelope);
        }
    }

    private void handleBillingSettled(JsonNode payload, EventEnvelope envelope) {
        if (!payload.hasNonNull("sessionId") || !payload.hasNonNull("operatorId")) {
            throw new InvalidEventEnvelopeException("billing.settled missing sessionId/operatorId");
        }
        if (!ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate, "ledger_schema", envelope.getEventId(),
                consumerGroup, KafkaTopics.BILLING_SETTLED)) {
            return;
        }

        long sessionId = payload.get("sessionId").asLong();
        String operatorOwner = String.valueOf(payload.get("operatorId").asLong());
        String currency = payload.path("currency").asText("INR");
        BigDecimal captured = payload.path("capturedAmount").decimalValue().setScale(2, RoundingMode.HALF_UP);
        BigDecimal platformFee = payload.path("platformFeeAmount").decimalValue().setScale(2, RoundingMode.HALF_UP);
        BigDecimal operatorNet = payload.path("operatorNetAmount").decimalValue().setScale(2, RoundingMode.HALF_UP);

        if (captured.compareTo(BigDecimal.ZERO) <= 0) {
            processedCount.incrementAndGet();
            return;
        }

        BigDecimal tax = captured.subtract(platformFee).subtract(operatorNet).setScale(2, RoundingMode.HALF_UP);
        if (tax.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidEventEnvelopeException("billing.settled fee+net exceeds capturedAmount");
        }

        List<EntryLine> lines = new ArrayList<>();
        lines.add(new EntryLine(
                AccountType.PAYMENT_CLEARING, "PLATFORM", Side.DEBIT, captured,
                "Driver payment settled for session " + sessionId));
        if (operatorNet.compareTo(BigDecimal.ZERO) > 0) {
            lines.add(new EntryLine(
                    AccountType.OPERATOR_PAYABLE, operatorOwner, Side.CREDIT, operatorNet,
                    "Operator share for session " + sessionId));
        }
        if (platformFee.compareTo(BigDecimal.ZERO) > 0) {
            lines.add(new EntryLine(
                    AccountType.PLATFORM_FEE_REVENUE, "PLATFORM", Side.CREDIT, platformFee,
                    "Platform commission for session " + sessionId));
        }
        if (tax.compareTo(BigDecimal.ZERO) > 0) {
            lines.add(new EntryLine(
                    AccountType.TAX_PAYABLE, "GST", Side.CREDIT, tax,
                    "GST payable for session " + sessionId));
        }

        journalService.postBalancedTransaction(
                new PostTransactionRequest(
                        "SETTLE-SESS-" + sessionId,
                        "SESSION-" + sessionId,
                        "SESSION_SETTLEMENT",
                        currency,
                        lines),
                envelope.getTraceId());
        processedCount.incrementAndGet();
    }

    private void handlePaymentRefunded(JsonNode payload, EventEnvelope envelope) {
        if (!payload.hasNonNull("paymentId")) {
            throw new InvalidEventEnvelopeException("payment.refunded missing paymentId");
        }
        if (!ProcessedEventJdbcStore.tryMarkProcessed(
                jdbcTemplate, "ledger_schema", envelope.getEventId(),
                consumerGroup, KafkaTopics.PAYMENT_REFUNDED)) {
            return;
        }

        long paymentId = payload.get("paymentId").asLong();
        BigDecimal refunded = payload.hasNonNull("refundedAmount")
                ? payload.get("refundedAmount").decimalValue().setScale(2, RoundingMode.HALF_UP)
                : payload.path("amount").decimalValue().setScale(2, RoundingMode.HALF_UP);
        if (refunded.compareTo(BigDecimal.ZERO) <= 0) {
            processedCount.incrementAndGet();
            return;
        }

        String currency = payload.path("currency").asText("INR");
        List<EntryLine> lines = List.of(
                new EntryLine(
                        AccountType.REFUND_LIABILITY, "PLATFORM", Side.DEBIT, refunded,
                        "Refund issued for payment " + paymentId),
                new EntryLine(
                        AccountType.PAYMENT_CLEARING, "PLATFORM", Side.CREDIT, refunded,
                        "Clearing outbound refund for payment " + paymentId));

        journalService.postBalancedTransaction(
                new PostTransactionRequest(
                        "REFUND-PAY-" + paymentId,
                        "PAYMENT-" + paymentId,
                        "PAYMENT_REFUND",
                        currency,
                        lines),
                envelope.getTraceId());
        processedCount.incrementAndGet();
    }

    public int getProcessedCount() {
        return processedCount.get();
    }
}
