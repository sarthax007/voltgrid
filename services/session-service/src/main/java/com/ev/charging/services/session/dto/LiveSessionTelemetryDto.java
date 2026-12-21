package com.ev.charging.services.session.dto;

import com.ev.charging.services.session.model.Session;

import java.math.BigDecimal;
import java.time.Instant;

public record LiveSessionTelemetryDto(
        Long sessionId,
        Long reservationId,
        Long chargerId,
        Session.SessionStatus status,
        BigDecimal energyKwh,
        BigDecimal currentPowerKw,
        BigDecimal peakPowerKw,
        BigDecimal costSoFar,
        BigDecimal quotedPricePerKwh,
        Integer socPercent,
        Long lastSeqNo,
        Instant updatedAt,
        String source) {

    public static LiveSessionTelemetryDto fromSession(Session s, String source) {
        return new LiveSessionTelemetryDto(
                s.getId(),
                s.getReservationId(),
                s.getChargerId(),
                s.getStatus(),
                s.getEnergyKwh(),
                s.getCurrentPowerKw(),
                s.getPeakPowerKw(),
                s.getCostSoFar(),
                s.getQuotedPricePerKwh(),
                s.getSocPercent(),
                s.getLastSeqNo(),
                s.getLastMeterAt() != null ? s.getLastMeterAt() : s.getUpdatedAt(),
                source);
    }
}
