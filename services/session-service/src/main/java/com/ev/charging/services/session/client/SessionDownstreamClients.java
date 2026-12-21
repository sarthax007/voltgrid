package com.ev.charging.services.session.client;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Synchronous REST abstraction for coordinating with reservation-service and operator-adapter-service.
 */
public interface SessionDownstreamClients {

    ReservationSnapshot getReservation(Long reservationId);

    void markReservationInProgress(Long reservationId, Long sessionId, String traceId);

    void markReservationCompleted(Long reservationId, Long sessionId, String traceId);

    OperatorStartOutcome startOperatorSession(
            Long sessionId,
            Long chargerId,
            String operatorCode,
            String idTag,
            String traceId);

    OperatorStopOutcome stopOperatorSession(
            Long sessionId,
            Long chargerId,
            String operatorCode,
            String operatorSessionRef,
            String traceId);

    OperatorChargerStatus getOperatorChargerStatus(Long chargerId, String operatorCode, String traceId);

    record ReservationSnapshot(
            Long reservationId,
            Long chargerId,
            String userId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            String status,
            BigDecimal quotedPricePerKwh) {
    }

    record OperatorStartOutcome(
            boolean accepted,
            boolean fallback,
            String operatorCode,
            String operatorSessionRef,
            String normalizedStatus,
            String message) {
    }

    record OperatorStopOutcome(
            boolean accepted,
            boolean fallback,
            String operatorCode,
            double finalEnergyKwh,
            String normalizedStatus,
            String message) {
    }

    record OperatorChargerStatus(
            String chargerId,
            String operatorCode,
            String status) {
    }
}
