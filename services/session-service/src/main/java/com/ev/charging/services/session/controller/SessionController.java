package com.ev.charging.services.session.controller;

import com.ev.charging.services.session.dto.IngestMeterReadingRequest;
import com.ev.charging.services.session.dto.LiveSessionTelemetryDto;
import com.ev.charging.services.session.dto.MeterReadingDto;
import com.ev.charging.services.session.dto.SessionResponse;
import com.ev.charging.services.session.dto.StartSessionRequest;
import com.ev.charging.services.session.dto.StopSessionRequest;
import com.ev.charging.services.session.service.SessionLifecycleService;
import com.ev.charging.services.session.service.SessionLifecycleService.SessionOperationOutcome;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/sessions", "/v1/sessions"})
@RequiredArgsConstructor
public class SessionController {

    private final SessionLifecycleService lifecycleService;

    @PostMapping("/start")
    public ResponseEntity<SessionResponse> startSession(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody StartSessionRequest request) {
        SessionOperationOutcome outcome = lifecycleService.startSession(idempotencyKey, request, traceId);
        return ResponseEntity.status(outcome.status()).body(outcome.body());
    }

    @PostMapping("/{sessionId}/stop")
    public ResponseEntity<SessionResponse> stopSession(
            @PathVariable Long sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestBody(required = false) StopSessionRequest request) {
        SessionOperationOutcome outcome = lifecycleService.stopSession(sessionId, idempotencyKey, request, traceId);
        return ResponseEntity.status(outcome.status()).body(outcome.body());
    }

    @PostMapping("/{sessionId}/readings")
    public LiveSessionTelemetryDto ingestReading(
            @PathVariable Long sessionId,
            @Valid @RequestBody IngestMeterReadingRequest request) {
        return lifecycleService.ingestMeterReading(sessionId, request, "session-http");
    }

    @GetMapping("/{sessionId}")
    public SessionResponse getOne(@PathVariable Long sessionId) {
        return lifecycleService.getSession(sessionId);
    }

    @GetMapping("/{sessionId}/live")
    public LiveSessionTelemetryDto getLive(@PathVariable Long sessionId) {
        return lifecycleService.getLiveTelemetry(sessionId);
    }

    @GetMapping("/{sessionId}/readings")
    public List<MeterReadingDto> getReadings(@PathVariable Long sessionId) {
        return lifecycleService.getOrderedReadings(sessionId);
    }

    @GetMapping
    public List<SessionResponse> list(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Long reservationId) {
        return lifecycleService.listSessions(userId, reservationId);
    }
}
