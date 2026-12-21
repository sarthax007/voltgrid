package com.ev.charging.services.reservation.service;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.model.ReservationIdempotencyRecord;
import com.ev.charging.services.model.ReservationOutboxEvent;
import com.ev.charging.services.model.ReservationTransition;
import com.ev.charging.services.repository.ReservationIdempotencyRepository;
import com.ev.charging.services.repository.ReservationOutboxEventRepository;
import com.ev.charging.services.repository.ReservationRepository;
import com.ev.charging.services.repository.ReservationTransitionRepository;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import com.ev.charging.services.reservation.dto.ReservationTransitionDto;
import com.ev.charging.services.reservation.dto.TransitionReservationRequest;
import com.ev.charging.services.reservation.lock.SlotLockHandle;
import com.ev.charging.services.reservation.lock.SlotLockService;
import com.ev.charging.services.reservation.statemachine.ReservationStateMachine;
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
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Core reservation lifecycle engine combining {@code Idempotency-Key} storage,
 * Redis distributed slot locks (with DB row-lock fallback), PostgreSQL GiST exclusion guards,
 * state machine transition logging, and {@link EventEnvelope} outbox writes.
 */
@Service
@RequiredArgsConstructor
public class ReservationCoreService {

    public static final String OP_CREATE = "CREATE";
    public static final String OP_TRANSITION = "TRANSITION";
    public static final String OP_CANCEL = "CANCEL";

    private final ReservationRepository reservationRepository;
    private final ReservationTransitionRepository transitionRepository;
    private final ReservationOutboxEventRepository outboxEventRepository;
    private final ReservationIdempotencyRepository idempotencyRepository;
    private final SlotLockService slotLockService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;
    private final SingleFlightExecutor singleFlightExecutor = new SingleFlightExecutor();

    public ReservationOperationResult createReservation(
            String idempotencyKey,
            CreateReservationRequest request,
            String correlationTraceId) {
        String key = requireIdempotencyKey(idempotencyKey);
        if (!request.endTime().isAfter(request.startTime())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "endTime must be after startTime");
        }

        BigDecimal deposit = request.depositAmount() != null ? request.depositAmount() : BigDecimal.ZERO;
        String pricePart = request.quotedPricePerKwh() != null
                ? request.quotedPricePerKwh().stripTrailingZeros().toPlainString()
                : "NONE";
        String canonical = OP_CREATE + "|" + request.chargerId() + "|" + request.userId().trim()
                + "|" + request.startTime() + "|" + request.endTime()
                + "|" + deposit.stripTrailingZeros().toPlainString() + "|" + pricePart;
        String requestHash = sha256Hex(canonical);

        Optional<ReservationIdempotencyRecord> existing = idempotencyRepository.findByIdempotencyKey(key);
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), OP_CREATE, requestHash);
        }

        IdempotentOutcome outcome = singleFlightExecutor.execute("RES_IDEM:" + key, () -> {
            Optional<ReservationIdempotencyRecord> recheck = idempotencyRepository.findByIdempotencyKey(key);
            if (recheck.isPresent()) {
                ReservationIdempotencyRecord rec = recheck.get();
                return new IdempotentOutcome(
                        rec.getOperation(),
                        rec.getRequestHash(),
                        HttpStatus.valueOf(rec.getResponseStatus()),
                        deserializeResponse(rec.getResponseBody()));
            }

            SlotLockHandle[] lockHolder = new SlotLockHandle[1];
            try {
                return transactionTemplate.execute(txStatus -> {
                    Optional<SlotLockHandle> acquired = slotLockService.tryAcquire(
                            request.chargerId(), request.startTime(), request.endTime());
                    lockHolder[0] = acquired.orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.CONFLICT,
                            "Charger slot is currently locked by another booking attempt"));

                    Reservation reservation = Reservation.of(
                            key,
                            request.chargerId(),
                            request.userId().trim(),
                            request.startTime(),
                            request.endTime());
                    reservation.setStationId(request.stationId());
                    reservation.setDepositAmount(deposit);
                    reservation.setQuotedPricePerKwh(request.quotedPricePerKwh());
                    reservation.setExpiresAt(Instant.now().plusSeconds(180));
                    reservation.setUpdatedAt(Instant.now());
                    Reservation saved = reservationRepository.saveAndFlush(reservation);

                    ReservationTransition initialTransition = recordTransition(
                            saved.getId(),
                            null,
                            ReservationStatus.PENDING_PAYMENT,
                            "Reservation created awaiting payment",
                            saved.getUserId());

                    writeOutboxEvent(
                            ReservationStateMachine.outboxTopicFor(ReservationStatus.PENDING_PAYMENT),
                            saved,
                            "Reservation created awaiting payment",
                            correlationTraceId);

                    ReservationResponse response = ReservationResponse.from(
                            saved, List.of(ReservationTransitionDto.from(initialTransition)));
                    saveIdempotencyRecord(key, OP_CREATE, requestHash, saved.getId(),
                            HttpStatus.CREATED.value(), response);
                    return new IdempotentOutcome(OP_CREATE, requestHash, HttpStatus.CREATED, response);
                });
            } finally {
                slotLockService.release(lockHolder[0]);
            }
        });

        if (outcome == null) {
            throw new IllegalStateException("Create reservation transaction returned null");
        }
        if (!OP_CREATE.equals(outcome.operation()) || !requestHash.equals(outcome.requestHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        return new ReservationOperationResult(outcome.status(), outcome.body());
    }

    public ReservationResponse transition(
            Long reservationId,
            String idempotencyKey,
            TransitionReservationRequest request,
            String correlationTraceId) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            String key = idempotencyKey.trim();
            String actorPart = request.actor() != null ? request.actor().trim() : "";
            String canonical = OP_TRANSITION + "|" + reservationId + "|" + request.targetStatus().name()
                    + "|" + request.reason().trim() + "|" + actorPart;
            String requestHash = sha256Hex(canonical);

            Optional<ReservationIdempotencyRecord> existing = idempotencyRepository.findByIdempotencyKey(key);
            if (existing.isPresent()) {
                return replayOrConflict(existing.get(), OP_TRANSITION, requestHash).body();
            }

            IdempotentOutcome outcome = singleFlightExecutor.execute("RES_IDEM:" + key, () -> {
                Optional<ReservationIdempotencyRecord> recheck = idempotencyRepository.findByIdempotencyKey(key);
                if (recheck.isPresent()) {
                    ReservationIdempotencyRecord rec = recheck.get();
                    return new IdempotentOutcome(
                            rec.getOperation(),
                            rec.getRequestHash(),
                            HttpStatus.valueOf(rec.getResponseStatus()),
                            deserializeResponse(rec.getResponseBody()));
                }
                return transactionTemplate.execute(txStatus -> {
                    ReservationResponse resp = applyTransitionInternal(reservationId, request, correlationTraceId);
                    saveIdempotencyRecord(key, OP_TRANSITION, requestHash, reservationId,
                            HttpStatus.OK.value(), resp);
                    return new IdempotentOutcome(OP_TRANSITION, requestHash, HttpStatus.OK, resp);
                });
            });
            if (outcome == null) {
                throw new IllegalStateException("Transition transaction returned null");
            }
            if (!OP_TRANSITION.equals(outcome.operation()) || !requestHash.equals(outcome.requestHash())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Idempotency-Key already used with a different request payload");
            }
            return outcome.body();
        }

        return transactionTemplate.execute(
                txStatus -> applyTransitionInternal(reservationId, request, correlationTraceId));
    }

    @Transactional(readOnly = true)
    public ReservationResponse getReservation(Long reservationId) {
        Reservation reservation = findReservationOrThrow(reservationId);
        List<ReservationTransitionDto> history = transitionRepository
                .findByReservationIdOrderByTransitionedAtAscIdAsc(reservationId).stream()
                .map(ReservationTransitionDto::from)
                .toList();
        return ReservationResponse.from(reservation, history);
    }

    @Transactional(readOnly = true)
    public List<ReservationResponse> listByUser(String userId) {
        return reservationRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(r -> ReservationResponse.from(r, List.of()))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ReservationResponse> listByCharger(Long chargerId) {
        return reservationRepository.findByChargerIdOrderByStartTimeAsc(chargerId).stream()
                .map(r -> ReservationResponse.from(r, List.of()))
                .toList();
    }

    private ReservationResponse applyTransitionInternal(
            Long reservationId,
            TransitionReservationRequest request,
            String correlationTraceId) {
        Reservation reservation = findReservationOrThrow(reservationId);
        ReservationStatus fromStatus = reservation.getStatus();
        ReservationStatus toStatus = request.targetStatus();
        ReservationStateMachine.assertTransitionAllowed(fromStatus, toStatus);

        reservation.setStatus(toStatus);
        reservation.setUpdatedAt(Instant.now());
        Reservation updated = reservationRepository.saveAndFlush(reservation);

        String actor = (request.actor() != null && !request.actor().isBlank())
                ? request.actor().trim()
                : "system";
        recordTransition(updated.getId(), fromStatus, toStatus, request.reason().trim(), actor);
        writeOutboxEvent(
                ReservationStateMachine.outboxTopicFor(toStatus),
                updated,
                request.reason().trim(),
                correlationTraceId);

        List<ReservationTransitionDto> history = transitionRepository
                .findByReservationIdOrderByTransitionedAtAscIdAsc(reservationId).stream()
                .map(ReservationTransitionDto::from)
                .toList();
        return ReservationResponse.from(updated, history);
    }

    public ReservationTransition recordTransition(
            Long reservationId,
            ReservationStatus from,
            ReservationStatus to,
            String reason,
            String actor) {
        ReservationTransition transition = new ReservationTransition();
        transition.setReservationId(reservationId);
        transition.setFromStatus(from);
        transition.setToStatus(to);
        transition.setReason(reason);
        transition.setActor(actor);
        transition.setTransitionedAt(Instant.now());
        return transitionRepository.save(transition);
    }

    public void writeOutboxEvent(
            String topic,
            Reservation reservation,
            String reason,
            String correlationTraceId) {
        String trace = (correlationTraceId != null && !correlationTraceId.isBlank())
                ? correlationTraceId
                : UUID.randomUUID().toString();

        Map<String, Object> payloadMap = new LinkedHashMap<>();
        payloadMap.put("reservationId", reservation.getId());
        payloadMap.put("stationId", reservation.getStationId());
        payloadMap.put("chargerId", reservation.getChargerId());
        payloadMap.put("userId", reservation.getUserId());
        payloadMap.put("status", reservation.getStatus().name());
        payloadMap.put("startTime", reservation.getStartTime().toString());
        payloadMap.put("endTime", reservation.getEndTime().toString());
        payloadMap.put("depositAmount", reservation.getDepositAmount());
        payloadMap.put("refundedAmount", reservation.getRefundedAmount());
        if (reservation.getPaymentId() != null) {
            payloadMap.put("paymentId", reservation.getPaymentId());
        }
        payloadMap.put("reason", reason);

        EventEnvelope envelope = new EventEnvelope(trace, "1.0", "reservation-service", Instant.now(), payloadMap);
        envelope.setEventType(topic);
        ReservationOutboxEvent outbox = new ReservationOutboxEvent();
        outbox.setAggregateId(reservation.getId().toString());
        outbox.setTraceId(UUID.randomUUID().toString());
        outbox.setTopic(topic);
        outbox.setPayload(serialize(envelope));
        outbox.setStatus("PENDING");
        outboxEventRepository.save(outbox);
    }

    public void saveIdempotencyRecord(
            String key,
            String operation,
            String requestHash,
            Long reservationId,
            int responseStatus,
            ReservationResponse response) {
        ReservationIdempotencyRecord record = new ReservationIdempotencyRecord();
        record.setIdempotencyKey(key);
        record.setOperation(operation);
        record.setRequestHash(requestHash);
        record.setReservationId(reservationId);
        record.setResponseStatus(responseStatus);
        record.setResponseBody(serialize(response));
        idempotencyRepository.save(record);
    }

    public ReservationOperationResult replayOrConflict(
            ReservationIdempotencyRecord record,
            String operation,
            String requestHash) {
        if (!operation.equals(record.getOperation()) || !requestHash.equals(record.getRequestHash())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        return new ReservationOperationResult(
                HttpStatus.valueOf(record.getResponseStatus()),
                deserializeResponse(record.getResponseBody()));
    }

    public Reservation findReservationOrThrow(Long reservationId) {
        return reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Reservation not found"));
    }

    public List<ReservationTransitionDto> loadTransitions(Long reservationId) {
        return transitionRepository
                .findByReservationIdOrderByTransitionedAtAscIdAsc(reservationId).stream()
                .map(ReservationTransitionDto::from)
                .toList();
    }

    public String requireIdempotencyKey(String key) {
        if (key == null || key.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key header is required");
        }
        return key.trim();
    }

    public String serialize(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize reservation JSON", ex);
        }
    }

    public ReservationResponse deserializeResponse(String json) {
        try {
            return objectMapper.readValue(json, ReservationResponse.class);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize stored reservation response", ex);
        }
    }

    public static String sha256Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record ReservationOperationResult(HttpStatus status, ReservationResponse body) {
    }

    private record IdempotentOutcome(
            String operation,
            String requestHash,
            HttpStatus status,
            ReservationResponse body) {
    }
}
