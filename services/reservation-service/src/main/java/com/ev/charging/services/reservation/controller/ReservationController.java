package com.ev.charging.services.reservation.controller;

import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.reservation.config.ReservationProperties;
import com.ev.charging.services.reservation.dto.CancelReservationRequest;
import com.ev.charging.services.reservation.dto.CreateReservationRequest;
import com.ev.charging.services.reservation.dto.ReservationResponse;
import com.ev.charging.services.reservation.dto.TransitionReservationRequest;
import com.ev.charging.services.reservation.service.ReservationBookingService;
import com.ev.charging.services.reservation.service.ReservationCoreService;
import com.ev.charging.services.reservation.service.ReservationCoreService.ReservationOperationResult;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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
@RequestMapping({"/reservations", "/v1/reservations"})
@RequiredArgsConstructor
public class ReservationController {

    private final ReservationCoreService reservationCoreService;
    private final ReservationBookingService reservationBookingService;
    private final ReservationProperties reservationProperties;

    @PostMapping
    public ResponseEntity<ReservationResponse> create(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestParam(defaultValue = "true") boolean autoAuthorize,
            @Valid @RequestBody CreateReservationRequest request) {
        ReservationOperationResult result = (autoAuthorize && reservationProperties.getOrchestration().isEnabled())
                ? reservationBookingService.bookReservation(idempotencyKey, request, traceId)
                : reservationCoreService.createReservation(idempotencyKey, request, traceId);
        return ResponseEntity.status(result.status()).body(result.body());
    }

    @GetMapping("/{reservationId}")
    public ReservationResponse getOne(@PathVariable Long reservationId) {
        return reservationCoreService.getReservation(reservationId);
    }

    @GetMapping
    public List<ReservationResponse> list(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Long chargerId) {
        if (chargerId != null) {
            return reservationCoreService.listByCharger(chargerId);
        }
        return reservationCoreService.listByUser(userId != null ? userId : "");
    }

    @PostMapping("/{reservationId}/confirm")
    public ReservationResponse confirm(
            @PathVariable Long reservationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        return reservationCoreService.transition(
                reservationId,
                idempotencyKey,
                new TransitionReservationRequest(ReservationStatus.CONFIRMED, "Payment confirmed", "payment-service"),
                traceId);
    }

    @PostMapping("/{reservationId}/cancel")
    public ReservationResponse cancelPost(
            @PathVariable Long reservationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestParam(defaultValue = "Cancelled by caller") String reason,
            @RequestBody(required = false) CancelReservationRequest body) {
        String resolvedReason = (body != null && body.reason() != null && !body.reason().isBlank())
                ? body.reason()
                : reason;
        String resolvedActor = (body != null && body.actor() != null) ? body.actor() : "driver";
        return reservationBookingService.cancelReservation(
                reservationId, idempotencyKey, resolvedReason, resolvedActor, traceId);
    }

    @DeleteMapping("/{reservationId}")
    public ReservationResponse cancelDelete(
            @PathVariable Long reservationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestParam(defaultValue = "Cancelled by caller") String reason) {
        return reservationBookingService.cancelReservation(
                reservationId, idempotencyKey, reason, "driver", traceId);
    }

    @PostMapping("/{reservationId}/expire")
    public ReservationResponse expire(
            @PathVariable Long reservationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        return reservationCoreService.transition(
                reservationId,
                idempotencyKey,
                new TransitionReservationRequest(ReservationStatus.EXPIRED, "Payment hold expired", "scheduler"),
                traceId);
    }

    @PostMapping("/{reservationId}/transition")
    public ReservationResponse transition(
            @PathVariable Long reservationId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody TransitionReservationRequest request) {
        return reservationCoreService.transition(reservationId, idempotencyKey, request, traceId);
    }
}
