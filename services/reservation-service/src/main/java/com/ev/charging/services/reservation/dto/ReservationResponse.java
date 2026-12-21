package com.ev.charging.services.reservation.dto;

import com.ev.charging.services.model.Reservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

public record ReservationResponse(
        Long reservationId,
        String idempotencyKey,
        Long stationId,
        Long chargerId,
        String userId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        Reservation.ReservationStatus status,
        BigDecimal depositAmount,
        BigDecimal quotedPricePerKwh,
        Long paymentId,
        String paymentStatus,
        BigDecimal refundedAmount,
        String cancellationReason,
        Instant cancelledAt,
        Instant expiresAt,
        Long version,
        Instant createdAt,
        Instant updatedAt,
        List<ReservationTransitionDto> transitions) {

    public static ReservationResponse from(Reservation r, List<ReservationTransitionDto> transitions) {
        return new ReservationResponse(
                r.getId(),
                r.getIdempotencyKey(),
                r.getStationId(),
                r.getChargerId(),
                r.getUserId(),
                r.getStartTime(),
                r.getEndTime(),
                r.getStatus(),
                r.getDepositAmount(),
                r.getQuotedPricePerKwh(),
                r.getPaymentId(),
                r.getPaymentStatus(),
                r.getRefundedAmount(),
                r.getCancellationReason(),
                r.getCancelledAt(),
                r.getExpiresAt(),
                r.getVersion(),
                r.getCreatedAt(),
                r.getUpdatedAt(),
                transitions);
    }
}
