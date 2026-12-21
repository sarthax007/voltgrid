package com.ev.charging.services.session.dto;

import com.ev.charging.services.session.model.Session;

import java.math.BigDecimal;
import java.time.Instant;

public record SessionResponse(
        Long sessionId,
        Long reservationId,
        Long chargerId,
        String userId,
        String operatorCode,
        String externalSessionRef,
        Session.SessionStatus status,
        Instant startedAt,
        Instant endedAt,
        BigDecimal quotedPricePerKwh,
        BigDecimal energyKwh,
        BigDecimal currentPowerKw,
        BigDecimal peakPowerKw,
        BigDecimal avgPowerKw,
        Integer socPercent,
        BigDecimal costSoFar,
        Long lastSeqNo,
        Instant lastMeterAt,
        Long readingCount,
        String failureReason,
        Long version,
        Instant createdAt,
        Instant updatedAt) {

    public static SessionResponse from(Session s) {
        return new SessionResponse(
                s.getId(),
                s.getReservationId(),
                s.getChargerId(),
                s.getUserId(),
                s.getOperatorCode(),
                s.getExternalSessionRef(),
                s.getStatus(),
                s.getStartedAt(),
                s.getEndedAt(),
                s.getQuotedPricePerKwh(),
                s.getEnergyKwh(),
                s.getCurrentPowerKw(),
                s.getPeakPowerKw(),
                s.getAvgPowerKw(),
                s.getSocPercent(),
                s.getCostSoFar(),
                s.getLastSeqNo(),
                s.getLastMeterAt(),
                s.getReadingCount(),
                s.getFailureReason(),
                s.getVersion(),
                s.getCreatedAt(),
                s.getUpdatedAt());
    }
}
