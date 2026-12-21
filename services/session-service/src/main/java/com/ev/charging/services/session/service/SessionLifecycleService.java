package com.ev.charging.services.session.service;

import com.ev.charging.services.session.client.SessionDownstreamClients;
import com.ev.charging.services.session.client.SessionDownstreamClients.OperatorStartOutcome;
import com.ev.charging.services.session.client.SessionDownstreamClients.OperatorStopOutcome;
import com.ev.charging.services.session.client.SessionDownstreamClients.ReservationSnapshot;
import com.ev.charging.services.session.config.SessionProperties;
import com.ev.charging.services.session.dto.IngestMeterReadingRequest;
import com.ev.charging.services.session.dto.LiveSessionTelemetryDto;
import com.ev.charging.services.session.dto.MeterReadingDto;
import com.ev.charging.services.session.dto.SessionResponse;
import com.ev.charging.services.session.dto.StartSessionRequest;
import com.ev.charging.services.session.dto.StopSessionRequest;
import com.ev.charging.services.session.model.MeterReading;
import com.ev.charging.services.session.model.Session;
import com.ev.charging.services.session.model.Session.SessionStatus;
import com.ev.charging.services.session.model.SessionIdempotencyRecord;
import com.ev.charging.services.session.model.SessionOutboxEvent;
import com.ev.charging.services.session.repository.MeterReadingRepository;
import com.ev.charging.services.session.repository.SessionIdempotencyRepository;
import com.ev.charging.services.session.repository.SessionOutboxEventRepository;
import com.ev.charging.services.session.repository.SessionRepository;
import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.ProcessedEventJdbcStore;
import com.ev.charging.shared.kafka.events.MeterValueEvent;
import com.ev.charging.shared.kafka.events.SessionLifecycleEvent;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Manages EV charging session lifecycle ({@code STARTING -> CHARGING -> COMPLETED / FAILED}),
 * reservation window checks, outbox events, Redis live telemetry, and monotonic partitioned
 * meter value ingestion.
 */
@Slf4j
@Service
public class SessionLifecycleService {

    public static final String TOPIC_SESSION_FAILED = "session.failed";
    public static final String EVENT_SESSION_METER_UPDATED = "session.meter_updated";

    private final SessionRepository sessionRepository;
    private final MeterReadingRepository meterReadingRepository;
    private final SessionOutboxEventRepository outboxEventRepository;
    private final SessionIdempotencyRepository idempotencyRepository;
    private final DailyPartitionService dailyPartitionService;
    private final LiveSessionTelemetryCache liveCache;
    private final SessionDownstreamClients downstreamClients;
    private final SessionProperties properties;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final Counter sessionsStartedCounter;
    private final Counter sessionsCompletedCounter;
    private final Counter readingsIngestedCounter;

    @Autowired
    public SessionLifecycleService(
            SessionRepository sessionRepository,
            MeterReadingRepository meterReadingRepository,
            SessionOutboxEventRepository outboxEventRepository,
            SessionIdempotencyRepository idempotencyRepository,
            DailyPartitionService dailyPartitionService,
            LiveSessionTelemetryCache liveCache,
            SessionDownstreamClients downstreamClients,
            SessionProperties properties,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this(
                sessionRepository,
                meterReadingRepository,
                outboxEventRepository,
                idempotencyRepository,
                dailyPartitionService,
                liveCache,
                downstreamClients,
                properties,
                jdbcTemplate,
                objectMapper,
                meterRegistry,
                Clock.systemUTC());
    }

    SessionLifecycleService(
            SessionRepository sessionRepository,
            MeterReadingRepository meterReadingRepository,
            SessionOutboxEventRepository outboxEventRepository,
            SessionIdempotencyRepository idempotencyRepository,
            DailyPartitionService dailyPartitionService,
            LiveSessionTelemetryCache liveCache,
            SessionDownstreamClients downstreamClients,
            SessionProperties properties,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry,
            Clock clock) {
        this.sessionRepository = sessionRepository;
        this.meterReadingRepository = meterReadingRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.idempotencyRepository = idempotencyRepository;
        this.dailyPartitionService = dailyPartitionService;
        this.liveCache = liveCache;
        this.downstreamClients = downstreamClients;
        this.properties = properties;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.sessionsStartedCounter = Counter.builder("voltgrid_sessions_started_total").register(meterRegistry);
        this.sessionsCompletedCounter = Counter.builder("voltgrid_sessions_completed_total").register(meterRegistry);
        this.readingsIngestedCounter = Counter.builder("voltgrid_meter_readings_ingested_total")
                .register(meterRegistry);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public SessionOperationOutcome startSession(
            String idempotencyKey,
            StartSessionRequest request,
            String rawTraceId) {
        String traceId = normalizeTraceId(rawTraceId);
        String requestHash = hashStartRequest(request);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<SessionIdempotencyRecord> existing = idempotencyRepository.findById(idempotencyKey.trim());
            if (existing.isPresent()) {
                return replayOrConflict(existing.get(), "START", requestHash);
            }
        }

        long resolvedReservationId = request.reservationId() != null ? request.reservationId() : 0L;
        Long resolvedChargerId = request.chargerId();
        String resolvedUserId = request.userId();
        BigDecimal pricePerKwh = request.quotedPricePerKwh() != null
                ? request.quotedPricePerKwh().setScale(4, RoundingMode.HALF_UP)
                : properties.getDefaultPricePerKwh().setScale(4, RoundingMode.HALF_UP);

        if (resolvedReservationId > 0L) {
            ReservationSnapshot reservation = downstreamClients.getReservation(resolvedReservationId);
            if (reservation == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Reservation not found");
            }
            if (!"CONFIRMED".equalsIgnoreCase(reservation.status())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Reservation must be CONFIRMED to start charging (current=" + reservation.status() + ")");
            }
            if (resolvedChargerId != null && !resolvedChargerId.equals(reservation.chargerId())) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Charger ID does not match reservation charger");
            }
            if (resolvedUserId != null && !resolvedUserId.isBlank()
                    && !resolvedUserId.equals(reservation.userId())) {
                throw new ResponseStatusException(
                        HttpStatus.FORBIDDEN, "User ID does not match reservation owner");
            }
            validateReservationWindow(reservation);
            resolvedChargerId = reservation.chargerId();
            resolvedUserId = reservation.userId();
            if (reservation.quotedPricePerKwh() != null) {
                pricePerKwh = reservation.quotedPricePerKwh().setScale(4, RoundingMode.HALF_UP);
            }
        } else {
            if (resolvedChargerId == null || resolvedUserId == null || resolvedUserId.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Walk-up session requires both chargerId and userId when reservationId is omitted");
            }
        }

        Instant now = Instant.now(clock);
        Session session = new Session();
        session.setReservationId(resolvedReservationId);
        session.setChargerId(resolvedChargerId);
        session.setUserId(resolvedUserId);
        session.setIdempotencyKey(idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey.trim() : null);
        session.setOperatorCode(request.operatorCode());
        session.setQuotedPricePerKwh(pricePerKwh);
        session.setStartedAt(now);
        session.setStatus(SessionStatus.STARTING);
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        session = sessionRepository.saveAndFlush(session);

        OperatorStartOutcome startOutcome;
        try {
            startOutcome = downstreamClients.startOperatorSession(
                    session.getId(), resolvedChargerId, request.operatorCode(), request.idTag(), traceId);
        } catch (Exception ex) {
            startOutcome = new OperatorStartOutcome(
                    false, true, request.operatorCode(), null, "UNKNOWN", ex.getMessage());
        }

        if (startOutcome == null || !startOutcome.accepted()) {
            String reason = startOutcome != null ? startOutcome.message() : "No response from operator adapter";
            session.setStatus(SessionStatus.FAILED);
            session.setEndedAt(Instant.now(clock));
            session.setFailureReason(truncate(reason, 480));
            session.setUpdatedAt(Instant.now(clock));
            session = sessionRepository.saveAndFlush(session);
            recordOutbox(session, TOPIC_SESSION_FAILED, traceId);
            liveCache.put(session);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "Operator rejected/failed start command: " + reason);
        }

        if (resolvedReservationId > 0L) {
            downstreamClients.markReservationInProgress(resolvedReservationId, session.getId(), traceId);
        }

        session.setExternalSessionRef(startOutcome.operatorSessionRef());
        if (startOutcome.operatorCode() != null && !startOutcome.operatorCode().isBlank()) {
            session.setOperatorCode(startOutcome.operatorCode());
        }
        session.setUpdatedAt(Instant.now(clock));
        session = sessionRepository.saveAndFlush(session);

        // Session enters STARTING awaiting confirmation event (charger.status.updated CHARGING or meter.values)
        liveCache.put(session);
        sessionsStartedCounter.increment();

        SessionResponse response = SessionResponse.from(session);
        saveIdempotency(idempotencyKey, "START", requestHash, HttpStatus.CREATED.value(), session.getId(), response);
        return new SessionOperationOutcome(HttpStatus.CREATED, response);
    }

    @Transactional
    public boolean confirmSessionStartedByCharger(Long chargerId, String traceId) {
        Optional<Session> candidate = sessionRepository
                .findFirstByChargerIdAndStatusOrderByIdDesc(chargerId, SessionStatus.STARTING);
        if (candidate.isEmpty()) {
            return false;
        }
        confirmStartingSession(candidate.get(), traceId);
        return true;
    }

    @Transactional
    public SessionResponse confirmSessionStartedById(Long sessionId, String traceId) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        if (session.getStatus() == SessionStatus.STARTING) {
            session = confirmStartingSession(session, traceId);
        }
        return SessionResponse.from(session);
    }

    @Transactional
    public void failStartingSession(Long sessionId, String reason, String traceId) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        if (session.getStatus() != SessionStatus.STARTING) {
            return;
        }
        Instant now = Instant.now(clock);
        session.setStatus(SessionStatus.FAILED);
        session.setEndedAt(now);
        session.setFailureReason(truncate(reason, 480));
        session.setUpdatedAt(now);
        session = sessionRepository.saveAndFlush(session);
        recordOutbox(session, TOPIC_SESSION_FAILED, normalizeTraceId(traceId));
        liveCache.put(session);
    }

    @Transactional
    public SessionOperationOutcome stopSession(
            Long sessionId,
            String idempotencyKey,
            StopSessionRequest request,
            String rawTraceId) {
        String traceId = normalizeTraceId(rawTraceId);
        String requestedEnergy = (request != null && request.finalEnergyKwh() != null)
                ? request.finalEnergyKwh().toPlainString()
                : "";
        String requestHash = hash("STOP|" + sessionId + "|" + requestedEnergy);
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            Optional<SessionIdempotencyRecord> existing = idempotencyRepository.findById(idempotencyKey.trim());
            if (existing.isPresent()) {
                return replayOrConflict(existing.get(), "STOP", requestHash);
            }
        }

        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        if (session.getStatus() == SessionStatus.COMPLETED) {
            SessionResponse alreadyDone = SessionResponse.from(session);
            saveIdempotency(idempotencyKey, "STOP", requestHash, HttpStatus.OK.value(), session.getId(), alreadyDone);
            return new SessionOperationOutcome(HttpStatus.OK, alreadyDone);
        }
        if (session.getStatus() == SessionStatus.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot stop a FAILED session");
        }

        OperatorStopOutcome stopOutcome;
        try {
            stopOutcome = downstreamClients.stopOperatorSession(
                    session.getId(),
                    session.getChargerId(),
                    session.getOperatorCode(),
                    session.getExternalSessionRef(),
                    traceId);
        } catch (Exception ex) {
            stopOutcome = new OperatorStopOutcome(
                    true, true, session.getOperatorCode(), 0.0, "UNKNOWN",
                    "Local completion after operator error: " + ex.getMessage());
        }

        if (stopOutcome != null && stopOutcome.finalEnergyKwh() > 0) {
            BigDecimal operatorFinalKwh = BigDecimal.valueOf(stopOutcome.finalEnergyKwh())
                    .setScale(4, RoundingMode.HALF_UP);
            if (operatorFinalKwh.compareTo(session.getEnergyKwh()) > 0) {
                session.setEnergyKwh(operatorFinalKwh);
            }
        }
        if (request != null && request.finalEnergyKwh() != null
                && request.finalEnergyKwh().compareTo(session.getEnergyKwh()) > 0) {
            session.setEnergyKwh(request.finalEnergyKwh().setScale(4, RoundingMode.HALF_UP));
        }

        Instant now = Instant.now(clock);
        session.setCostSoFar(session.getEnergyKwh()
                .multiply(session.getQuotedPricePerKwh())
                .setScale(4, RoundingMode.HALF_UP));
        session.setCurrentPowerKw(BigDecimal.ZERO.setScale(3, RoundingMode.HALF_UP));
        session.setStatus(SessionStatus.COMPLETED);
        session.setEndedAt(now);
        session.setUpdatedAt(now);
        session = sessionRepository.saveAndFlush(session);

        recordOutbox(session, KafkaTopics.SESSION_COMPLETED, traceId);
        liveCache.put(session);
        if (session.getReservationId() != null && session.getReservationId() > 0L) {
            downstreamClients.markReservationCompleted(session.getReservationId(), session.getId(), traceId);
        }
        sessionsCompletedCounter.increment();

        SessionResponse response = SessionResponse.from(session);
        saveIdempotency(idempotencyKey, "STOP", requestHash, HttpStatus.OK.value(), session.getId(), response);
        return new SessionOperationOutcome(HttpStatus.OK, response);
    }

    @Transactional
    public LiveSessionTelemetryDto ingestMeterReading(
            Long sessionId,
            IngestMeterReadingRequest request,
            String consumerGroup) {
        String traceId = normalizeTraceId(request.traceId());
        if (request.eventId() != null && !request.eventId().isBlank()) {
            boolean fresh = ProcessedEventJdbcStore.tryMarkProcessed(
                    jdbcTemplate,
                    "session_schema",
                    request.eventId().trim(),
                    consumerGroup != null ? consumerGroup : "session-http",
                    KafkaTopics.METER_VALUES);
            if (!fresh) {
                return getLiveTelemetry(sessionId);
            }
        }

        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        if (session.getStatus() == SessionStatus.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot ingest readings for FAILED session");
        }
        if (session.getStatus() == SessionStatus.STARTING) {
            session = confirmStartingSession(session, traceId);
        }

        Instant readingInstant = request.recordedAt() != null ? request.recordedAt() : Instant.now(clock);
        LocalDateTime readingTs = LocalDateTime.ofInstant(readingInstant, ZoneOffset.UTC).withNano(0);
        long seqNo = request.seqNo() != null ? request.seqNo() : 0L;

        // Deduplicate natural key on (session_id, seq_no) or (session_id, ts)
        boolean duplicateReading = (seqNo > 0 && meterReadingRepository.existsBySessionIdAndSeqNo(sessionId, seqNo))
                || (seqNo == 0 && meterReadingRepository.existsBySessionIdAndTs(sessionId, readingTs));
        if (duplicateReading) {
            return getLiveTelemetry(sessionId);
        }

        dailyPartitionService.ensurePartitionForDate(readingTs.toLocalDate());

        BigDecimal kwh = request.kwh().setScale(4, RoundingMode.HALF_UP);
        BigDecimal powerKw = request.powerKw().setScale(3, RoundingMode.HALF_UP);
        BigDecimal voltageV = request.voltageV() != null
                ? request.voltageV().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal currentA = request.currentA() != null
                ? request.currentA().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        int soc = request.socPercent() != null ? request.socPercent() : session.getSocPercent();

        MeterReading entity = new MeterReading();
        entity.setSessionId(sessionId);
        entity.setTs(readingTs);
        entity.setKwh(kwh);
        entity.setPowerKw(powerKw);
        entity.setVoltageV(voltageV);
        entity.setCurrentA(currentA);
        entity.setSocPercent(soc);
        entity.setSeqNo(seqNo > 0 ? seqNo : null);
        meterReadingRepository.saveAndFlush(entity);

        // Monotonic energy total and chronological live power/SoC updates prevent out-of-order corruption
        if (kwh.compareTo(session.getEnergyKwh()) > 0) {
            session.setEnergyKwh(kwh);
        }
        if (powerKw.compareTo(session.getPeakPowerKw()) > 0) {
            session.setPeakPowerKw(powerKw);
        }

        long count = session.getReadingCount() != null ? session.getReadingCount() : 0L;
        BigDecimal nextAvg = session.getAvgPowerKw()
                .multiply(BigDecimal.valueOf(count))
                .add(powerKw)
                .divide(BigDecimal.valueOf(count + 1L), 3, RoundingMode.HALF_UP);
        session.setAvgPowerKw(nextAvg);
        session.setReadingCount(count + 1L);

        boolean isChronologicallyNewer = (seqNo > 0 && seqNo >= session.getLastSeqNo())
                || (seqNo == 0 && (session.getLastMeterAt() == null
                || !readingInstant.isBefore(session.getLastMeterAt())));
        if (isChronologicallyNewer) {
            session.setCurrentPowerKw(powerKw);
            session.setSocPercent(Math.max(session.getSocPercent(), soc));
            if (seqNo > session.getLastSeqNo()) {
                session.setLastSeqNo(seqNo);
            }
            if (session.getLastMeterAt() == null || readingInstant.isAfter(session.getLastMeterAt())) {
                session.setLastMeterAt(readingInstant);
            }
        }

        session.setCostSoFar(session.getEnergyKwh()
                .multiply(session.getQuotedPricePerKwh())
                .setScale(4, RoundingMode.HALF_UP));
        session.setUpdatedAt(Instant.now(clock));
        session = sessionRepository.saveAndFlush(session);

        recordMeterOutbox(session, readingInstant, kwh, powerKw, voltageV, currentA, soc, traceId);
        liveCache.put(session);
        readingsIngestedCounter.increment();
        return LiveSessionTelemetryDto.fromSession(session, "POSTGRES_AND_REDIS");
    }

    @Transactional(readOnly = true)
    public SessionResponse getSession(Long sessionId) {
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        return SessionResponse.from(session);
    }

    @Transactional(readOnly = true)
    public List<SessionResponse> listSessions(String userId, Long reservationId) {
        if (reservationId != null) {
            return sessionRepository.findByReservationId(reservationId).stream()
                    .map(SessionResponse::from)
                    .toList();
        }
        return sessionRepository.findByUserIdOrderByCreatedAtDesc(userId != null ? userId : "").stream()
                .map(SessionResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public LiveSessionTelemetryDto getLiveTelemetry(Long sessionId) {
        Optional<LiveSessionTelemetryDto> cached = liveCache.get(sessionId);
        if (cached.isPresent()) {
            return cached.get();
        }
        Session session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found"));
        return LiveSessionTelemetryDto.fromSession(session, "POSTGRES_FALLBACK");
    }

    @Transactional(readOnly = true)
    public List<MeterReadingDto> getOrderedReadings(Long sessionId) {
        if (!sessionRepository.existsById(sessionId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Session not found");
        }
        return meterReadingRepository.findOrderedReadings(sessionId).stream()
                .map(MeterReadingDto::from)
                .toList();
    }

    private Session confirmStartingSession(Session session, String traceId) {
        session.setStatus(SessionStatus.CHARGING);
        session.setUpdatedAt(Instant.now(clock));
        session = sessionRepository.saveAndFlush(session);
        recordOutbox(session, KafkaTopics.SESSION_STARTED, normalizeTraceId(traceId));
        liveCache.put(session);
        return session;
    }

    private void validateReservationWindow(ReservationSnapshot reservation) {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime earliest = reservation.startTime().minusMinutes(properties.getWindowGraceMinutes());
        if (now.isBefore(earliest)) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Session cannot start before reservation window (" + reservation.startTime() + ")");
        }
        if (now.isAfter(reservation.endTime())) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Reservation window already ended at " + reservation.endTime());
        }
    }

    private void recordOutbox(Session session, String topic, String traceId) {
        SessionLifecycleEvent payload = new SessionLifecycleEvent(
                session.getId(),
                session.getReservationId(),
                session.getChargerId(),
                session.getUserId(),
                session.getStatus().name(),
                session.getEnergyKwh().doubleValue());
        saveOutboxEnvelope(session.getId().toString(), topic, topic, traceId, payload);
    }

    private void recordMeterOutbox(
            Session session,
            Instant recordedAt,
            BigDecimal kwh,
            BigDecimal powerKw,
            BigDecimal voltageV,
            BigDecimal currentA,
            int soc,
            String traceId) {
        MeterValueEvent payload = new MeterValueEvent(
                session.getId(),
                String.valueOf(session.getChargerId()),
                session.getOperatorCode() != null ? session.getOperatorCode() : "OCPP_SIM_A",
                powerKw.doubleValue(),
                kwh.doubleValue(),
                voltageV.doubleValue(),
                currentA.doubleValue(),
                soc,
                recordedAt);
        saveOutboxEnvelope(
                session.getId().toString(),
                KafkaTopics.METER_VALUES,
                EVENT_SESSION_METER_UPDATED,
                traceId,
                payload);
    }

    private void saveOutboxEnvelope(
            String aggregateId,
            String topic,
            String eventType,
            String traceId,
            Object payload) {
        EventEnvelope envelope = EventEnvelope.of(eventType, traceId, "session-service", payload);
        SessionOutboxEvent outbox = new SessionOutboxEvent();
        outbox.setAggregateId(aggregateId);
        outbox.setTraceId(traceId);
        outbox.setTopic(topic);
        outbox.setPayload(serialize(envelope));
        outbox.setStatus("PENDING");
        outboxEventRepository.save(outbox);
    }

    private SessionOperationOutcome replayOrConflict(
            SessionIdempotencyRecord record,
            String operation,
            String requestHash) {
        if (!record.getOperation().equals(operation) || !record.getRequestHash().equals(requestHash)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Idempotency-Key already used with a different request payload");
        }
        try {
            SessionResponse cached = objectMapper.readValue(record.getResponseBody(), SessionResponse.class);
            return new SessionOperationOutcome(HttpStatus.valueOf(record.getHttpStatus()), cached);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Corrupt idempotency record for key=" + record.getIdempotencyKey(), ex);
        }
    }

    private void saveIdempotency(
            String idempotencyKey,
            String operation,
            String requestHash,
            int status,
            Long sessionId,
            SessionResponse response) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return;
        }
        SessionIdempotencyRecord rec = new SessionIdempotencyRecord();
        rec.setIdempotencyKey(idempotencyKey.trim());
        rec.setOperation(operation);
        rec.setRequestHash(requestHash);
        rec.setHttpStatus(status);
        rec.setSessionId(sessionId);
        rec.setResponseBody(serialize(response));
        idempotencyRepository.save(rec);
    }

    private String hashStartRequest(StartSessionRequest req) {
        return hash("START|" + req.reservationId() + "|" + req.chargerId() + "|"
                + req.userId() + "|" + req.idTag() + "|" + req.operatorCode() + "|" + req.quotedPricePerKwh());
    }

    private String serialize(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON payload", ex);
        }
    }

    private static String normalizeTraceId(String raw) {
        return (raw == null || raw.isBlank()) ? UUID.randomUUID().toString() : raw.trim();
    }

    private static String hash(String raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static String truncate(String val, int maxLen) {
        if (val == null) {
            return null;
        }
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }

    public record SessionOperationOutcome(HttpStatus status, SessionResponse body) {
    }
}
