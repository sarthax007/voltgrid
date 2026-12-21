package com.ev.charging.services.billing.service;

import com.ev.charging.services.billing.client.BillingDownstreamClients;
import com.ev.charging.services.billing.client.BillingDownstreamClients.PaymentSnapshot;
import com.ev.charging.services.billing.client.BillingDownstreamClients.SessionSnapshot;
import com.ev.charging.services.billing.config.BillingProperties;
import com.ev.charging.services.billing.dto.CalculateInvoiceRequest;
import com.ev.charging.services.billing.dto.InvoiceResponse;
import com.ev.charging.services.billing.model.BillingOutboxEvent;
import com.ev.charging.services.billing.model.Invoice;
import com.ev.charging.services.billing.repository.BillingOutboxEventRepository;
import com.ev.charging.services.billing.repository.InvoiceRepository;
import com.ev.charging.services.billing.service.BillingCalculationService.BillingCalculationInput;
import com.ev.charging.services.billing.service.BillingCalculationService.BillingCalculationResult;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.BillingInvoiceEvent;
import com.ev.charging.shared.kafka.events.BillingSettledEvent;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Generates idempotent itemized invoices and PDFs per completed session, settles payment holds
 * via {@code payment-service}, and emits {@code billing.invoice.generated} and {@code billing.settled}
 * events through {@code billing_schema.outbox_events}.
 */
@Slf4j
@Service
public class BillingInvoiceService {

    private final InvoiceRepository invoiceRepository;
    private final BillingOutboxEventRepository outboxEventRepository;
    private final BillingCalculationService calculationService;
    private final InvoicePdfGenerator pdfGenerator;
    private final BillingDownstreamClients downstreamClients;
    private final BillingProperties properties;
    private final ObjectMapper objectMapper;
    private final Counter invoicesGeneratedCounter;

    public BillingInvoiceService(
            InvoiceRepository invoiceRepository,
            BillingOutboxEventRepository outboxEventRepository,
            BillingCalculationService calculationService,
            InvoicePdfGenerator pdfGenerator,
            BillingDownstreamClients downstreamClients,
            BillingProperties properties,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.invoiceRepository = invoiceRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.calculationService = calculationService;
        this.pdfGenerator = pdfGenerator;
        this.downstreamClients = downstreamClients;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.invoicesGeneratedCounter = Counter.builder("voltgrid_billing_invoices_generated_total")
                .register(meterRegistry);
    }

    @Transactional
    public InvoiceOperationOutcome calculateOrGetInvoice(CalculateInvoiceRequest request, String rawTraceId) {
        String traceId = (rawTraceId == null || rawTraceId.isBlank())
                ? UUID.randomUUID().toString()
                : rawTraceId.trim();

        Optional<Invoice> existing = invoiceRepository.findBySessionId(request.sessionId());
        if (existing.isPresent()) {
            return new InvoiceOperationOutcome(HttpStatus.OK, InvoiceResponse.from(existing.get()));
        }

        Optional<SessionSnapshot> sessionSnap = downstreamClients.getSession(request.sessionId());
        Long resolvedReservationId = request.reservationId() != null
                ? request.reservationId()
                : sessionSnap.map(SessionSnapshot::reservationId).orElse(0L);

        BigDecimal savedQuoteRate = request.unitPricePerKwh() != null
                ? request.unitPricePerKwh()
                : sessionSnap.map(SessionSnapshot::quotedPricePerKwh)
                        .orElse(properties.getDefaultUnitPricePerKwh());

        BigDecimal energyKwh = request.energyKwh() != null
                ? request.energyKwh()
                : sessionSnap.map(SessionSnapshot::energyKwh).orElse(BigDecimal.ZERO);

        BillingCalculationResult calc = calculationService.calculate(new BillingCalculationInput(
                energyKwh,
                savedQuoteRate,
                request.sessionFee() != null ? request.sessionFee() : properties.getDefaultSessionFee(),
                request.idleMinutes() != null ? request.idleMinutes() : 0,
                request.freeIdleMinutes() != null
                        ? request.freeIdleMinutes()
                        : properties.getDefaultFreeIdleMinutes(),
                request.idleFeePerMin() != null ? request.idleFeePerMin() : properties.getDefaultIdleFeePerMin(),
                request.gstRate() != null ? request.gstRate() : properties.getDefaultGstRate(),
                request.commissionPct() != null ? request.commissionPct() : properties.getDefaultCommissionPct()));

        String currency = (request.currency() != null && !request.currency().isBlank())
                ? request.currency().trim()
                : properties.getCurrency();
        Long operatorId = request.operatorId() != null ? request.operatorId() : 1L;

        Invoice invoice = new Invoice();
        invoice.setInvoiceNumber("INV-" + request.sessionId() + "-"
                + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        invoice.setSessionId(request.sessionId());
        invoice.setReservationId(resolvedReservationId != null ? resolvedReservationId : 0L);
        invoice.setUserId(request.userId());
        invoice.setOperatorId(operatorId);
        invoice.setPaymentId(request.paymentId());
        invoice.setEnergyKwh(calc.energyKwh());
        invoice.setUnitPricePerKwh(calc.unitPricePerKwh());
        invoice.setEnergyAmount(calc.energyAmount());
        invoice.setSessionFee(calc.sessionFee());
        invoice.setIdleMinutes(calc.idleMinutes());
        invoice.setFreeIdleMinutes(calc.freeIdleMinutes());
        invoice.setIdleFeePerMin(calc.idleFeePerMin());
        invoice.setIdleFee(calc.idleFee());
        invoice.setSubtotalAmount(calc.subtotalAmount());
        invoice.setGstRate(calc.gstRate());
        invoice.setTaxAmount(calc.taxAmount());
        invoice.setTotalAmount(calc.totalAmount());
        invoice.setCommissionPct(calc.commissionPct());
        invoice.setPlatformFeeAmount(calc.platformFeeAmount());
        invoice.setOperatorNetAmount(calc.operatorNetAmount());
        invoice.setCurrency(currency);

        SettlementOutcome settlement = settlePayment(invoice, traceId);
        invoice.setPaymentId(settlement.paymentId());
        invoice.setSettlementStatus(settlement.status());
        invoice.setCapturedAmount(settlement.capturedAmount());
        invoice.setRefundedAmount(settlement.refundedAmount());
        invoice.setPdfContent(pdfGenerator.renderPdf(invoice));
        Instant now = Instant.now();
        invoice.setCreatedAt(now);
        invoice.setUpdatedAt(now);

        invoice = invoiceRepository.saveAndFlush(invoice);

        saveOutbox(
                invoice.getSessionId().toString(),
                KafkaTopics.BILLING_INVOICE_GENERATED,
                traceId,
                new BillingInvoiceEvent(
                        invoice.getId(),
                        invoice.getSessionId(),
                        invoice.getUserId(),
                        invoice.getTotalAmount().doubleValue(),
                        invoice.getCurrency()));

        saveOutbox(
                invoice.getSessionId().toString(),
                KafkaTopics.BILLING_SETTLED,
                traceId,
                new BillingSettledEvent(
                        invoice.getId(),
                        invoice.getSessionId(),
                        invoice.getPaymentId(),
                        invoice.getUserId(),
                        invoice.getOperatorId(),
                        invoice.getCapturedAmount().doubleValue(),
                        invoice.getRefundedAmount().doubleValue(),
                        invoice.getPlatformFeeAmount().doubleValue(),
                        invoice.getOperatorNetAmount().doubleValue(),
                        invoice.getCurrency(),
                        invoice.getSettlementStatus(),
                        now));

        invoicesGeneratedCounter.increment();
        return new InvoiceOperationOutcome(HttpStatus.CREATED, InvoiceResponse.from(invoice));
    }

    @Transactional(readOnly = true)
    public InvoiceResponse getInvoiceBySession(Long sessionId) {
        Invoice invoice = invoiceRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Invoice not found for session " + sessionId));
        return InvoiceResponse.from(invoice);
    }

    @Transactional(readOnly = true)
    public byte[] getInvoicePdfBySession(Long sessionId) {
        Invoice invoice = invoiceRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Invoice PDF not found for session " + sessionId));
        return invoice.getPdfContent();
    }

    @Transactional(readOnly = true)
    public List<InvoiceResponse> listByUser(String userId) {
        return invoiceRepository.findByUserIdOrderByCreatedAtDesc(userId != null ? userId : "").stream()
                .map(InvoiceResponse::from)
                .toList();
    }

    private SettlementOutcome settlePayment(Invoice invoice, String traceId) {
        Optional<PaymentSnapshot> optPayment = downstreamClients.resolvePayment(
                invoice.getPaymentId(), invoice.getReservationId());
        if (optPayment.isEmpty()) {
            return new SettlementOutcome(
                    invoice.getPaymentId(), "PENDING_PAYMENT_SETTLEMENT",
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }

        PaymentSnapshot payment = optPayment.get();
        try {
            BigDecimal total = invoice.getTotalAmount();
            if ("AUTHORIZED".equalsIgnoreCase(payment.status())) {
                BigDecimal hold = payment.authorizedAmount() != null ? payment.authorizedAmount() : payment.amount();
                BigDecimal captureAmt = total.min(hold).setScale(2, RoundingMode.HALF_UP);
                PaymentSnapshot captured = downstreamClients.capturePayment(
                        payment.paymentId(),
                        captureAmt,
                        "bill-cap-" + invoice.getSessionId() + "-" + payment.paymentId(),
                        traceId);
                BigDecimal capturedVal = captured.capturedAmount() != null
                        ? captured.capturedAmount().setScale(2, RoundingMode.HALF_UP)
                        : captureAmt;
                BigDecimal releasedVal = hold.subtract(captureAmt).max(BigDecimal.ZERO)
                        .setScale(2, RoundingMode.HALF_UP);
                String status = total.compareTo(hold) <= 0 ? "SETTLED" : "PARTIAL_CAPTURE_OVERAGE";
                return new SettlementOutcome(payment.paymentId(), status, capturedVal, releasedVal);
            }

            if ("CAPTURED".equalsIgnoreCase(payment.status())) {
                BigDecimal alreadyCaptured = payment.capturedAmount() != null
                        ? payment.capturedAmount().setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                if (alreadyCaptured.compareTo(total) > 0) {
                    BigDecimal excess = alreadyCaptured.subtract(total).setScale(2, RoundingMode.HALF_UP);
                    PaymentSnapshot refunded = downstreamClients.refundPayment(
                            payment.paymentId(),
                            excess,
                            "Unused pre-authorized deposit release for session " + invoice.getSessionId(),
                            "bill-ref-" + invoice.getSessionId() + "-" + payment.paymentId(),
                            traceId);
                    BigDecimal refundedVal = refunded.refundedAmount() != null
                            ? refunded.refundedAmount().setScale(2, RoundingMode.HALF_UP)
                            : excess;
                    return new SettlementOutcome(
                            payment.paymentId(), "SETTLED_WITH_REFUND", alreadyCaptured, refundedVal);
                }
                return new SettlementOutcome(
                        payment.paymentId(), "SETTLED", alreadyCaptured,
                        BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            }

            return new SettlementOutcome(
                    payment.paymentId(), "SETTLED",
                    payment.capturedAmount() != null ? payment.capturedAmount() : BigDecimal.ZERO,
                    payment.refundedAmount() != null ? payment.refundedAmount() : BigDecimal.ZERO);
        } catch (Exception ex) {
            log.warn("Payment settlement failed for session={} payment={}: {}",
                    invoice.getSessionId(), payment.paymentId(), ex.getMessage());
            return new SettlementOutcome(
                    payment.paymentId(), "SETTLEMENT_FAILED",
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }
    }

    private void saveOutbox(String aggregateId, String topic, String traceId, Object payload) {
        EventEnvelope envelope = EventEnvelope.of(topic, traceId, "billing-service", payload);
        BillingOutboxEvent row = new BillingOutboxEvent();
        row.setAggregateId(aggregateId);
        row.setTraceId(traceId);
        row.setTopic(topic);
        try {
            row.setPayload(objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize billing outbox envelope", ex);
        }
        row.setStatus("PENDING");
        outboxEventRepository.save(row);
    }

    private record SettlementOutcome(
            Long paymentId,
            String status,
            BigDecimal capturedAmount,
            BigDecimal refundedAmount) {
    }

    public record InvoiceOperationOutcome(HttpStatus status, InvoiceResponse body) {
    }
}
