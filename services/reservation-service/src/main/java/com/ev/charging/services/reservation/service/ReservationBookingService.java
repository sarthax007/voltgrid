package com.ev.charging.services.reservation.service;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.model.ReservationIdempotencyRecord;
import com.ev.charging.services.repository.ReservationIdempotencyRepository;
import com.ev.charging.services.repository.ReservationRepository;
import com.ev.charging.services.reservation.client.AvailabilityServiceClient;
import com.ev.charging.services.reservation.client.AvailabilityServiceClient.ChargerLiveAvailability;
import com.ev.charging.services.reservation.client.PaymentServiceClient;
import com.ev.charging.services.reservation.client.PaymentServiceClient.PaymentPreAuthResult;
import com.ev.charging.services.reservation.client.PaymentServiceClient.PaymentRefundResult;
import com.ev.charging.services.reservation.client.StationServiceClient;
import com.ev.charging.services.reservation.client.StationServiceClient.StationChargerValidation;
import com.ev.charging.services.reservation.config.ReservationProperties;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import com.ev.charging.services.reservation.lock.SlotLockHandle;
import com.ev.charging.services.reservation.lock.SlotLockService;
import com.ev.charging.services.reservation.service.ReservationCoreService.ReservationOperationResult;
import com.ev.charging.services.reservation.statemachine.ReservationStateMachine;
import com.ev.charging.shared.cache.SingleFlightExecutor;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Orchestrates end-to-end reservation booking (catalog/availability validation, slot lock,
 * {@code PENDING_PAYMENT}, {@code payment-service} pre-authorization, {@code CONFIRMED} or {@code EXPIRED})
 * and cutoff-based cancellation with deposit refunds.
 */
@Service
@RequiredArgsConstructor
public class ReservationBookingService {

    private static final String OP_BOOK = "BOOK";
    private static final Set<String> IMMEDIATE_BUSY_STATUSES = Set.of("OCCUPIED", "CHARGING", "RESERVED");

    private final ReservationProperties properties;
    private final ReservationCoreService coreService;
    private final ReservationRepository reservationRepository;
    private final ReservationIdempotencyRepository idempotencyRepository;
    private final SlotLockService slotLockService;
    private final StationServiceClient stationServiceClient;
    private final AvailabilityServiceClient availabilityServiceClient;
    private final PaymentServiceClient paymentServiceClient;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final SingleFlightExecutor singleFlightExecutor = new SingleFlightExecutor();

    public ReservationOperationResult bookReservation(
            String idempotencyKey,
            CreateReservationRequest request,
            String correlationTraceId) {
        String key = coreService.requireIdempotencyKey(idempotencyKey);
        if (!request.endTime().isAfter(request.startTime())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endTime must be after startTime");
        }

        BigDecimal requestedDeposit = request.depositAmount() != null
                ? request.depositAmount()
                : properties.getBooking().getDefaultDepositAmount();
        String pricePart = request.quotedPricePerKwh() != null
                ? request.quotedPricePerKwh().stripTrailingZeros().toPlainString()
                : "AUTO";
        String stationPart = request.stationId() != null ? request.stationId().toString() : "NONE";
        String canonical = OP_BOOK + "|" + stationPart + "|" + request.chargerId() + "|"
                + request.userId().trim() + "|" + request.startTime() + "|" + request.endTime() + "|"
                + requestedDeposit.stripTrailingZeros().toPlainString() + "|" + pricePart;
        String requestHash = ReservationCoreService.sha256Hex(canonical);

        Optional<ReservationIdempotencyRecord> existing = idempotencyRepository.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            return coreService.replayOrConflict(existing.get(), OP_BOOK, requestHash);
        }

        BookingOutcome outcome = singleFlightExecutor.execute("BOOK_IDEM:" + key, () -> {
            Optional<ReservationIdempotencyRecord> recheck = idempotencyRepository.findByIdempotencyKey(key);
            if (recheck.isPresent()) {
                ReservationIdempotencyRecord rec = recheck.get();
                return new BookingOutcome(
                        rec.getOperation(),
                        rec.getRequestHash(),
                        HttpStatus.valueOf(rec.getResponseStatus()),
                        coreService.deserializeResponse(rec.getResponseBody()));
            }

            BigDecimal effectivePrice = resolveStationAndAvailability(request);
            SlotLockHandle lockHandle = slotLockService
                    .tryAcquire(request.chargerId(), request.startTime(), request.endTime())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Charger slot is currently locked by another booking attempt"));

            try {
                Reservation pending = transactionTemplate.execute(tx -> createPending(
                        key, request, requestedDeposit, effectivePrice, lockHandle, correlationTraceId));
                if (pending == null) {
                    throw new IllegalStateException("Pending reservation creation returned null");
                }

                PaymentPreAuthResult preAuth = executePreAuth(pending, request, requestedDeposit, correlationTraceId);
                return transactionTemplate.execute(tx -> finalizeBooking(
                        pending.getId(), key, requestHash, preAuth, correlationTraceId));
            } finally {
                slotLockService.release(lockHandle);
            }
        });

        if (outcome == null) {
            throw new IllegalStateException("Booking returned null outcome");
        }
        if (!OP_BOOK.equals(outcome.operation()) || !requestHash.equals(outcome.requestHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        return new ReservationOperationResult(outcome.status(), outcome.body());
    }

    public ReservationResponse cancelReservation(
            Long reservationId,
            String idempotencyKey,
            String reason,
            String actor,
            String correlationTraceId) {
        String effectiveReason = (reason != null && !reason.isBlank()) ? reason.trim() : "Cancelled by caller";
        String effectiveActor = (actor != null && !actor.isBlank()) ? actor.trim() : "driver";

        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            String key = idempotencyKey.trim();
            String canonical = ReservationCoreService.OP_CANCEL + "|" + reservationId
                    + "|" + effectiveReason + "|" + effectiveActor;
            String requestHash = ReservationCoreService.sha256Hex(canonical);

            Optional<ReservationIdempotencyRecord> existing = idempotencyRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                return coreService.replayOrConflict(
                        existing.get(), ReservationCoreService.OP_CANCEL, requestHash).body();
            }

            BookingOutcome outcome = singleFlightExecutor.execute("CANCEL_IDEM:" + key, () -> {
                Optional<ReservationIdempotencyRecord> recheck = idempotencyRepository.findByIdempotencyKey(key);
                if (recheck.isPresent()) {
                    ReservationIdempotencyRecord rec = recheck.get();
                    return new BookingOutcome(
                            rec.getOperation(),
                            rec.getRequestHash(),
                            HttpStatus.valueOf(rec.getResponseStatus()),
                            coreService.deserializeResponse(rec.getResponseBody()));
                }
                ReservationResponse response = executeCancelFlow(
                        reservationId, effectiveReason, effectiveActor, correlationTraceId);
                transactionTemplate.executeWithoutResult(tx -> coreService.saveIdempotencyRecord(
                        key, ReservationCoreService.OP_CANCEL, requestHash,
                        reservationId, HttpStatus.OK.value(), response));
                return new BookingOutcome(ReservationCoreService.OP_CANCEL, requestHash, HttpStatus.OK, response);
            });
            if (outcome == null) {
                throw new IllegalStateException("Cancel returned null outcome");
            }
            if (!ReservationCoreService.OP_CANCEL.equals(outcome.operation())
                    || !requestHash.equals(outcome.requestHash())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency-Key already used with a different request payload");
            }
            return outcome.body();
        }

        return executeCancelFlow(reservationId, effectiveReason, effectiveActor, correlationTraceId);
    }

    public BigDecimal computeRefundAmount(Reservation reservation, LocalDateTime cancellationTime) {
        if (reservation.getStatus() != ReservationStatus.CONFIRMED) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal deposit = reservation.getDepositAmount() != null
                ? reservation.getDepositAmount()
                : BigDecimal.ZERO;
        if (deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        LocalDateTime cutoff = reservation.getStartTime()
                .minusMinutes(properties.getCancellation().getCutoffMinutes());
        if (!cancellationTime.isAfter(cutoff)) {
            return deposit.setScale(2, RoundingMode.HALF_UP);
        }
        return deposit.multiply(properties.getCancellation().getAfterCutoffRefundRatio())
                .setScale(2, RoundingMode.HALF_UP);
    }

    private ReservationResponse executeCancelFlow(
            Long reservationId,
            String reason,
            String actor,
            String correlationTraceId) {
        Reservation snapshot = coreService.findReservationOrThrow(reservationId);
        ReservationStateMachine.assertTransitionAllowed(snapshot.getStatus(), ReservationStatus.CANCELLED);

        LocalDateTime nowLocal = LocalDateTime.now(clock);
        BigDecimal refundAmount = computeRefundAmount(snapshot, nowLocal);
        String policyLabel = snapshot.getStatus() != ReservationStatus.CONFIRMED
                ? "NO_CHARGE_PENDING"
                : (!nowLocal.isAfter(snapshot.getStartTime()
                        .minusMinutes(properties.getCancellation().getCutoffMinutes()))
                        ? "FULL_REFUND_BEFORE_CUTOFF"
                        : "PARTIAL_REFUND_AFTER_CUTOFF");

        PaymentRefundResult refundResult = null;
        if (snapshot.getPaymentId() != null && refundAmount.compareTo(BigDecimal.ZERO) > 0) {
            refundResult = paymentServiceClient.refundDeposit(
                    "res-cap-" + reservationId,
                    "res-ref-" + reservationId,
                    snapshot.getPaymentId(),
                    snapshot.getPaymentStatus(),
                    snapshot.getDepositAmount(),
                    refundAmount,
                    reason + " [" + policyLabel + "]",
                    correlationTraceId);
            if (!refundResult.succeeded()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Payment refund failed: " + refundResult.failureReason());
            }
        }

        final PaymentRefundResult finalRefund = refundResult;
        return transactionTemplate.execute(tx -> {
            Reservation current = coreService.findReservationOrThrow(reservationId);
            ReservationStatus from = current.getStatus();
            ReservationStateMachine.assertTransitionAllowed(from, ReservationStatus.CANCELLED);

            current.setStatus(ReservationStatus.CANCELLED);
            current.setRefundedAmount(refundAmount);
            current.setCancellationReason(reason + " (" + policyLabel + ")");
            current.setCancelledAt(Instant.now(clock));
            current.setUpdatedAt(Instant.now(clock));
            if (finalRefund != null && finalRefund.paymentStatus() != null) {
                current.setPaymentStatus(finalRefund.paymentStatus());
            }
            Reservation saved = reservationRepository.saveAndFlush(current);

            String transitionReason = reason + " [" + policyLabel + ", refund=" + refundAmount + "]";
            coreService.recordTransition(saved.getId(), from, ReservationStatus.CANCELLED, transitionReason, actor);
            coreService.writeOutboxEvent(
                    ReservationStateMachine.outboxTopicFor(ReservationStatus.CANCELLED),
                    saved,
                    transitionReason,
                    correlationTraceId);
            return ReservationResponse.from(saved, coreService.loadTransitions(saved.getId()));
        });
    }

    private BigDecimal resolveStationAndAvailability(CreateReservationRequest request) {
        BigDecimal price = request.quotedPricePerKwh();
        if (request.stationId() != null) {
            StationChargerValidation validation = stationServiceClient.validateAndQuote(
                    request.stationId(), request.chargerId());
            if ("OUT_OF_SERVICE".equalsIgnoreCase(validation.chargerStatus())
                    || "FAULTED".equalsIgnoreCase(validation.chargerStatus())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Charger is not operational: " + validation.chargerStatus());
            }
            if (price == null) {
                price = validation.pricePerKwh();
            }
        }

        ChargerLiveAvailability live = availabilityServiceClient.getChargerAvailability(request.chargerId());
        String status = live.status() != null ? live.status().toUpperCase(Locale.ROOT) : "UNKNOWN";
        if ("FAULTED".equals(status) || "OFFLINE".equals(status)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Charger is currently " + status);
        }
        LocalDateTime immediateHorizon = LocalDateTime.now(clock).plusMinutes(30);
        if (!request.startTime().isAfter(immediateHorizon) && IMMEDIATE_BUSY_STATUSES.contains(status)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Charger is currently " + status + " for immediate booking");
        }
        return price;
    }

    private Reservation createPending(
            String idempotencyKey,
            CreateReservationRequest request,
            BigDecimal deposit,
            BigDecimal quotedPrice,
            SlotLockHandle outerLockHandle,
            String correlationTraceId) {
        if (outerLockHandle.backend() == SlotLockHandle.LockBackend.DATABASE_ROW_LOCK) {
            slotLockService.acquireDatabaseRowLock(request.chargerId());
        }

        Reservation reservation = Reservation.of(
                idempotencyKey,
                request.chargerId(),
                request.userId().trim(),
                request.startTime(),
                request.endTime());
        reservation.setStationId(request.stationId());
        reservation.setDepositAmount(deposit);
        reservation.setQuotedPricePerKwh(quotedPrice);
        reservation.setExpiresAt(Instant.now(clock).plusSeconds(properties.getBooking().getHoldTtlSeconds()));
        reservation.setUpdatedAt(Instant.now(clock));
        Reservation saved = reservationRepository.saveAndFlush(reservation);

        coreService.recordTransition(
                saved.getId(),
                null,
                ReservationStatus.PENDING_PAYMENT,
                "Reservation initiated awaiting payment pre-authorization",
                saved.getUserId());
        coreService.writeOutboxEvent(
                ReservationStateMachine.outboxTopicFor(ReservationStatus.PENDING_PAYMENT),
                saved,
                "Reservation initiated awaiting payment pre-authorization",
                correlationTraceId);
        return saved;
    }

    private PaymentPreAuthResult executePreAuth(
            Reservation pending,
            CreateReservationRequest request,
            BigDecimal deposit,
            String correlationTraceId) {
        if (deposit == null || deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return PaymentPreAuthResult.approved(null);
        }
        return paymentServiceClient.preAuthorize(
                "res-preauth-" + pending.getId(),
                pending.getId(),
                pending.getUserId(),
                deposit,
                request.currency() != null ? request.currency() : "INR",
                request.paymentMethodToken(),
                correlationTraceId);
    }

    private BookingOutcome finalizeBooking(
            Long reservationId,
            String idempotencyKey,
            String requestHash,
            PaymentPreAuthResult preAuth,
            String correlationTraceId) {
        Reservation current = coreService.findReservationOrThrow(reservationId);
        ReservationStatus from = current.getStatus();

        HttpStatus httpStatus;
        if (preAuth.approved()) {
            ReservationStateMachine.assertTransitionAllowed(from, ReservationStatus.CONFIRMED);
            current.setStatus(ReservationStatus.CONFIRMED);
            current.setPaymentId(preAuth.paymentId());
            current.setPaymentStatus(preAuth.paymentStatus());
            current.setUpdatedAt(Instant.now(clock));
            Reservation saved = reservationRepository.saveAndFlush(current);

            String reason = "Payment pre-authorization approved";
            coreService.recordTransition(saved.getId(), from, ReservationStatus.CONFIRMED, reason, "payment-service");
            coreService.writeOutboxEvent(
                    ReservationStateMachine.outboxTopicFor(ReservationStatus.CONFIRMED),
                    saved,
                    reason,
                    correlationTraceId);
            httpStatus = HttpStatus.CREATED;
            ReservationResponse response = ReservationResponse.from(saved, coreService.loadTransitions(saved.getId()));
            coreService.saveIdempotencyRecord(
                    idempotencyKey, OP_BOOK, requestHash, saved.getId(), httpStatus.value(), response);
            return new BookingOutcome(OP_BOOK, requestHash, httpStatus, response);
        }

        ReservationStateMachine.assertTransitionAllowed(from, ReservationStatus.EXPIRED);
        current.setStatus(ReservationStatus.EXPIRED);
        current.setPaymentId(preAuth.paymentId());
        current.setPaymentStatus(preAuth.paymentStatus());
        current.setUpdatedAt(Instant.now(clock));
        Reservation saved = reservationRepository.saveAndFlush(current);

        String reason = preAuth.failureReason() != null
                ? preAuth.failureReason()
                : "Payment pre-authorization declined or timed out";
        coreService.recordTransition(saved.getId(), from, ReservationStatus.EXPIRED, reason, "payment-service");
        coreService.writeOutboxEvent(
                ReservationStateMachine.outboxTopicFor(ReservationStatus.EXPIRED),
                saved,
                reason,
                correlationTraceId);
        httpStatus = preAuth.timedOut() ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.PAYMENT_REQUIRED;
        ReservationResponse response = ReservationResponse.from(saved, coreService.loadTransitions(saved.getId()));
        coreService.saveIdempotencyRecord(
                idempotencyKey, OP_BOOK, requestHash, saved.getId(), httpStatus.value(), response);
        return new BookingOutcome(OP_BOOK, requestHash, httpStatus, response);
    }

    private record BookingOutcome(
            String operation,
            String requestHash,
            HttpStatus status,
            ReservationResponse body) {
    }
}
