package com.ev.charging.services.payment.service;

import com.ev.charging.services.model.OutboxEvent;
import com.ev.charging.services.model.Payment;
import com.ev.charging.services.model.PaymentIdempotencyRecord;
import com.ev.charging.services.model.PaymentWebhookEvent;
import com.ev.charging.services.payment.dto.CaptureRequest;
import com.ev.charging.services.payment.dto.GatewayWebhookEvent;
import com.ev.charging.services.payment.dto.PaymentResponse;
import com.ev.charging.services.payment.dto.PreAuthRequest;
import com.ev.charging.services.payment.dto.RefundRequest;
import com.ev.charging.services.payment.dto.WebhookAckResponse;
import com.ev.charging.services.payment.gateway.GatewayOutcome;
import com.ev.charging.services.payment.gateway.GatewayResponse;
import com.ev.charging.services.payment.gateway.PaymentGateway;
import com.ev.charging.services.payment.gateway.WebhookSignatureService;
import com.ev.charging.services.repository.OutboxEventRepository;
import com.ev.charging.services.repository.PaymentIdempotencyRepository;
import com.ev.charging.services.repository.PaymentRepository;
import com.ev.charging.services.repository.PaymentWebhookEventRepository;
import com.ev.charging.shared.cache.SingleFlightExecutor;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Orchestrates payment pre-authorization, capture, refund, status queries,
 * signed webhook ingestion, strict {@code Idempotency-Key} replay/conflict handling,
 * and transactional outbox event persistence without storing card data.
 */
@Service
@RequiredArgsConstructor
public class PaymentLifecycleService {

    private static final String OP_PREAUTH = "PREAUTH";
    private static final String OP_CAPTURE = "CAPTURE";
    private static final String OP_REFUND = "REFUND";

    private final PaymentRepository paymentRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final PaymentIdempotencyRepository idempotencyRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final PaymentGateway paymentGateway;
    private final WebhookSignatureService webhookSignatureService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final SingleFlightExecutor singleFlightExecutor = new SingleFlightExecutor();

    public PaymentOperationResult preAuthorize(
            String idempotencyKey,
            PreAuthRequest request,
            String correlationTraceId) {
        String key = requireIdempotencyKey(idempotencyKey);
        String currency = normalizeCurrency(request.currency());
        String canonical = OP_PREAUTH + "|" + request.reservationId() + "|" + request.userId().trim()
                + "|" + request.amount().stripTrailingZeros().toPlainString() + "|" + currency;
        String requestHash = sha256Hex(canonical);

        return executeIdempotent(OP_PREAUTH, key, requestHash, () -> {
            Payment payment = Payment.of(key, request.amount().doubleValue(), paymentGateway.activeMode());
            payment.setUserId(request.userId().trim());
            payment.setReservationId(request.reservationId());
            payment.setPaymentType(OP_PREAUTH);
            payment.setCurrency(currency);
            payment.setRequestHash(requestHash);
            payment = paymentRepository.save(payment);

            GatewayResponse gw = paymentGateway.preAuthorize(
                    key, request.reservationId(), payment.getUserId(), request.amount(), currency);

            HttpStatus httpStatus;
            String outboxType;
            if (gw.isSuccess()) {
                payment.setStatus(Payment.PaymentStatus.AUTHORIZED);
                payment.setAuthorizedAmount(request.amount().doubleValue());
                payment.setTransactionId(gw.transactionId());
                payment.setGatewayRef(gw.gatewayRef());
                httpStatus = HttpStatus.CREATED;
                outboxType = "payment.authorized";
            } else {
                payment.setStatus(Payment.PaymentStatus.FAILED);
                payment.setGatewayRef(gw.gatewayRef());
                payment.setFailureReason(gw.failureMessage());
                httpStatus = gw.outcome() == GatewayOutcome.TIMEOUT
                        ? HttpStatus.GATEWAY_TIMEOUT
                        : HttpStatus.PAYMENT_REQUIRED;
                outboxType = "payment.failed";
            }
            payment.setUpdatedAt(Instant.now());
            payment = paymentRepository.save(payment);

            writeOutboxEvent(outboxType, payment, correlationTraceId);
            PaymentResponse response = PaymentResponse.from(payment);
            saveIdempotencyRecord(key, OP_PREAUTH, requestHash, payment.getId(), httpStatus.value(), response);
            return new IdempotentOutcome(OP_PREAUTH, requestHash, httpStatus, response);
        });
    }

    public PaymentOperationResult capture(
            Long paymentId,
            String idempotencyKey,
            CaptureRequest request,
            String correlationTraceId) {
        String key = requireIdempotencyKey(idempotencyKey);
        BigDecimal requestedAmount = request != null ? request.amount() : null;
        String canonical = OP_CAPTURE + "|" + paymentId + "|"
                + (requestedAmount != null ? requestedAmount.stripTrailingZeros().toPlainString() : "FULL");
        String requestHash = sha256Hex(canonical);

        return executeIdempotent(OP_CAPTURE, key, requestHash, () -> {
            Payment payment = findPaymentOrThrow(paymentId);
            if (payment.getStatus() != Payment.PaymentStatus.AUTHORIZED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Payment cannot be captured in status " + payment.getStatus());
            }

            BigDecimal authorized = BigDecimal.valueOf(
                    payment.getAuthorizedAmount() != null ? payment.getAuthorizedAmount() : payment.getAmount());
            BigDecimal captureAmount = requestedAmount != null ? requestedAmount : authorized;
            if (captureAmount.compareTo(BigDecimal.ZERO) <= 0 || captureAmount.compareTo(authorized) > 0) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "Capture amount must be > 0 and <= authorized amount (" + authorized + ")");
            }

            GatewayResponse gw = paymentGateway.capture(
                    key, payment.getGatewayRef(), captureAmount, payment.getCurrency());

            HttpStatus httpStatus;
            String outboxType;
            if (gw.isSuccess()) {
                payment.setStatus(Payment.PaymentStatus.CAPTURED);
                payment.setPaymentType(OP_CAPTURE);
                payment.setCapturedAmount(captureAmount.doubleValue());
                payment.setTransactionId(gw.transactionId());
                httpStatus = HttpStatus.OK;
                outboxType = "payment.captured";
            } else {
                payment.setStatus(Payment.PaymentStatus.FAILED);
                payment.setFailureReason(gw.failureMessage());
                httpStatus = gw.outcome() == GatewayOutcome.TIMEOUT
                        ? HttpStatus.GATEWAY_TIMEOUT
                        : HttpStatus.PAYMENT_REQUIRED;
                outboxType = "payment.failed";
            }
            payment.setUpdatedAt(Instant.now());
            payment = paymentRepository.save(payment);

            writeOutboxEvent(outboxType, payment, correlationTraceId);
            PaymentResponse response = PaymentResponse.from(payment);
            saveIdempotencyRecord(key, OP_CAPTURE, requestHash, payment.getId(), httpStatus.value(), response);
            return new IdempotentOutcome(OP_CAPTURE, requestHash, httpStatus, response);
        });
    }

    public PaymentOperationResult refund(
            Long paymentId,
            String idempotencyKey,
            RefundRequest request,
            String correlationTraceId) {
        String key = requireIdempotencyKey(idempotencyKey);
        BigDecimal requestedAmount = request != null ? request.amount() : null;
        String reason = (request != null && request.reason() != null) ? request.reason().trim() : "";
        String canonical = OP_REFUND + "|" + paymentId + "|"
                + (requestedAmount != null ? requestedAmount.stripTrailingZeros().toPlainString() : "FULL")
                + "|" + reason;
        String requestHash = sha256Hex(canonical);

        return executeIdempotent(OP_REFUND, key, requestHash, () -> {
            Payment payment = findPaymentOrThrow(paymentId);
            if (payment.getStatus() != Payment.PaymentStatus.CAPTURED
                    && payment.getStatus() != Payment.PaymentStatus.COMPLETED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Payment cannot be refunded in status " + payment.getStatus());
            }

            BigDecimal remaining = BigDecimal.valueOf(payment.getCapturedAmount() - payment.getRefundedAmount());
            BigDecimal refundAmount = requestedAmount != null ? requestedAmount : remaining;
            if (refundAmount.compareTo(BigDecimal.ZERO) <= 0 || refundAmount.compareTo(remaining) > 0) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "Refund amount must be > 0 and <= refundable amount (" + remaining + ")");
            }

            GatewayResponse gw = paymentGateway.refund(
                    key, payment.getGatewayRef(), refundAmount, payment.getCurrency(), reason);

            HttpStatus httpStatus;
            String outboxType;
            if (gw.isSuccess()) {
                payment.setRefundedAmount(payment.getRefundedAmount() + refundAmount.doubleValue());
                payment.setStatus(Payment.PaymentStatus.REFUNDED);
                payment.setPaymentType(OP_REFUND);
                payment.setTransactionId(gw.transactionId());
                httpStatus = HttpStatus.OK;
                outboxType = "payment.refunded";
            } else {
                payment.setFailureReason(gw.failureMessage());
                httpStatus = gw.outcome() == GatewayOutcome.TIMEOUT
                        ? HttpStatus.GATEWAY_TIMEOUT
                        : HttpStatus.PAYMENT_REQUIRED;
                outboxType = "payment.refund_failed";
            }
            payment.setUpdatedAt(Instant.now());
            payment = paymentRepository.save(payment);

            writeOutboxEvent(outboxType, payment, correlationTraceId);
            PaymentResponse response = PaymentResponse.from(payment);
            saveIdempotencyRecord(key, OP_REFUND, requestHash, payment.getId(), httpStatus.value(), response);
            return new IdempotentOutcome(OP_REFUND, requestHash, httpStatus, response);
        });
    }

    @Transactional(readOnly = true)
    public PaymentResponse getPayment(Long paymentId) {
        return PaymentResponse.from(findPaymentOrThrow(paymentId));
    }

    @Transactional(readOnly = true)
    public List<PaymentResponse> getPaymentsByReservation(Long reservationId) {
        return paymentRepository.findByReservationIdOrderByCreatedAtDesc(reservationId).stream()
                .map(PaymentResponse::from)
                .toList();
    }

    @Transactional
    public WebhookAckResponse processWebhook(String signatureHeader, String rawPayload, String correlationTraceId) {
        webhookSignatureService.verifyOrThrow(signatureHeader, rawPayload);
        GatewayWebhookEvent event = parseWebhook(rawPayload);

        Optional<PaymentWebhookEvent> existing = webhookEventRepository.findByEventId(event.eventId());
        if (existing.isPresent()) {
            return new WebhookAckResponse(event.eventId(), event.gatewayRef(), "DUPLICATE_IGNORED", false);
        }

        Payment payment = paymentRepository.findByGatewayRef(event.gatewayRef())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Unknown gatewayRef: " + event.gatewayRef()));

        PaymentWebhookEvent webhookRecord = new PaymentWebhookEvent();
        webhookRecord.setEventId(event.eventId());
        webhookRecord.setGatewayRef(event.gatewayRef());
        webhookRecord.setEventType(event.eventType());
        webhookRecord.setPayload(rawPayload);
        webhookEventRepository.save(webhookRecord);

        applyWebhookTransition(payment, event);
        payment.setUpdatedAt(Instant.now());
        paymentRepository.save(payment);

        writeOutboxEvent("payment.webhook." + event.eventType().toLowerCase(Locale.ROOT), payment, correlationTraceId);
        return new WebhookAckResponse(event.eventId(), event.gatewayRef(), "PROCESSED", true);
    }

    private PaymentOperationResult executeIdempotent(
            String operation,
            String idempotencyKey,
            String requestHash,
            Supplier<IdempotentOutcome> action) {
        Optional<PaymentIdempotencyRecord> existing = idempotencyRepository.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            return replayOrThrowConflict(existing.get(), operation, requestHash);
        }

        IdempotentOutcome outcome = singleFlightExecutor.execute("IDEM:" + idempotencyKey, () -> {
            Optional<PaymentIdempotencyRecord> recheck = idempotencyRepository.findByIdempotencyKey(idempotencyKey);
            if (recheck.isPresent()) {
                PaymentIdempotencyRecord rec = recheck.get();
                return new IdempotentOutcome(
                        rec.getOperation(),
                        rec.getRequestHash(),
                        HttpStatus.valueOf(rec.getResponseStatus()),
                        deserializePayment(rec.getResponseBody()));
            }
            return transactionTemplate.execute(status -> action.get());
        });

        if (outcome == null) {
            throw new IllegalStateException("Payment transaction returned null outcome");
        }
        if (!operation.equals(outcome.operation()) || !requestHash.equals(outcome.requestHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        return new PaymentOperationResult(outcome.status(), outcome.body());
    }

    private PaymentOperationResult replayOrThrowConflict(
            PaymentIdempotencyRecord record,
            String operation,
            String requestHash) {
        if (!operation.equals(record.getOperation()) || !requestHash.equals(record.getRequestHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        return new PaymentOperationResult(
                HttpStatus.valueOf(record.getResponseStatus()),
                deserializePayment(record.getResponseBody()));
    }

    private void applyWebhookTransition(Payment payment, GatewayWebhookEvent event) {
        String normalizedType = event.eventType().trim().toUpperCase(Locale.ROOT);
        switch (normalizedType) {
            case "PAYMENT.AUTHORIZED", "AUTHORIZED" -> {
                if (payment.getStatus() == Payment.PaymentStatus.PENDING) {
                    payment.setStatus(Payment.PaymentStatus.AUTHORIZED);
                    payment.setAuthorizedAmount(
                            event.amount() != null ? event.amount().doubleValue() : payment.getAmount());
                    if (event.transactionId() != null) {
                        payment.setTransactionId(event.transactionId());
                    }
                }
            }
            case "PAYMENT.CAPTURED", "CAPTURED" -> {
                if (payment.getStatus() == Payment.PaymentStatus.PENDING
                        || payment.getStatus() == Payment.PaymentStatus.AUTHORIZED) {
                    payment.setStatus(Payment.PaymentStatus.CAPTURED);
                    payment.setPaymentType(OP_CAPTURE);
                    payment.setCapturedAmount(
                            event.amount() != null ? event.amount().doubleValue() : payment.getAmount());
                    if (event.transactionId() != null) {
                        payment.setTransactionId(event.transactionId());
                    }
                }
            }
            case "PAYMENT.REFUNDED", "REFUNDED" -> {
                if (payment.getStatus() == Payment.PaymentStatus.CAPTURED
                        || payment.getStatus() == Payment.PaymentStatus.COMPLETED) {
                    payment.setStatus(Payment.PaymentStatus.REFUNDED);
                    payment.setPaymentType(OP_REFUND);
                    double refundAmt = event.amount() != null
                            ? event.amount().doubleValue()
                            : payment.getCapturedAmount();
                    payment.setRefundedAmount(refundAmt);
                }
            }
            case "PAYMENT.FAILED", "FAILED" -> {
                if (payment.getStatus() == Payment.PaymentStatus.PENDING
                        || payment.getStatus() == Payment.PaymentStatus.AUTHORIZED) {
                    payment.setStatus(Payment.PaymentStatus.FAILED);
                    if (event.failureReason() != null) {
                        payment.setFailureReason(event.failureReason());
                    }
                }
            }
            default -> throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unsupported webhook eventType: " + event.eventType());
        }
    }

    private void writeOutboxEvent(String eventType, Payment payment, String correlationTraceId) {
        String trace = (correlationTraceId != null && !correlationTraceId.isBlank())
                ? correlationTraceId
                : UUID.randomUUID().toString();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("paymentId", payment.getId());
        body.put("reservationId", payment.getReservationId());
        body.put("userId", payment.getUserId());
        body.put("status", payment.getStatus().name());
        body.put("paymentType", payment.getPaymentType());
        body.put("amount", payment.getAmount());
        body.put("authorizedAmount", payment.getAuthorizedAmount());
        body.put("capturedAmount", payment.getCapturedAmount());
        body.put("refundedAmount", payment.getRefundedAmount());
        body.put("currency", payment.getCurrency());
        body.put("gatewayRef", payment.getGatewayRef());
        body.put("transactionId", payment.getTransactionId());
        if (payment.getFailureReason() != null) {
            body.put("failureReason", payment.getFailureReason());
        }

        EventEnvelope envelope = new EventEnvelope(trace, "1.0", "payment-service", Instant.now(), body);
        envelope.setEventType(eventType);
        OutboxEvent outbox = new OutboxEvent();
        String txUuid = UUID.randomUUID().toString();
        outbox.setAggregateId(payment.getId() != null ? payment.getId().toString() : txUuid);
        outbox.setTraceId(txUuid);
        outbox.setType(eventType);
        outbox.setPayload(serialize(envelope));
        outbox.setStatus("PENDING");
        outboxEventRepository.save(outbox);
    }

    private void saveIdempotencyRecord(
            String key,
            String operation,
            String requestHash,
            Long paymentId,
            int responseStatus,
            PaymentResponse response) {
        PaymentIdempotencyRecord record = new PaymentIdempotencyRecord();
        record.setIdempotencyKey(key);
        record.setOperation(operation);
        record.setRequestHash(requestHash);
        record.setPaymentId(paymentId);
        record.setResponseStatus(responseStatus);
        record.setResponseBody(serialize(response));
        idempotencyRepository.save(record);
    }

    private Payment findPaymentOrThrow(Long paymentId) {
        return paymentRepository.findById(paymentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Payment not found"));
    }

    private String requireIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key header is required");
        }
        return idempotencyKey.trim();
    }

    private String normalizeCurrency(String currency) {
        return (currency == null || currency.isBlank()) ? "INR" : currency.trim().toUpperCase(Locale.ROOT);
    }

    private GatewayWebhookEvent parseWebhook(String rawPayload) {
        try {
            GatewayWebhookEvent event = objectMapper.readValue(rawPayload, GatewayWebhookEvent.class);
            if (event.eventId() == null || event.eventId().isBlank()
                    || event.gatewayRef() == null || event.gatewayRef().isBlank()
                    || event.eventType() == null || event.eventType().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Webhook missing required fields");
            }
            return event;
        } catch (JsonProcessingException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed webhook JSON");
        }
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    private PaymentResponse deserializePayment(String json) {
        try {
            return objectMapper.readValue(json, PaymentResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize stored payment response", ex);
        }
    }

    private static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record PaymentOperationResult(HttpStatus status, PaymentResponse body) {
    }

    private record IdempotentOutcome(
            String operation,
            String requestHash,
            HttpStatus status,
            PaymentResponse body) {
    }
}
