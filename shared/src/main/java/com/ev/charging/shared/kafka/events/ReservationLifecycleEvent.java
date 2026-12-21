package com.ev.charging.shared.kafka.events;

import java.math.BigDecimal;

public record ReservationLifecycleEvent(
        Long reservationId,
        Long stationId,
        Long chargerId,
        String userId,
        String status,
        BigDecimal depositAmount,
        BigDecimal refundedAmount,
        String reason) {
}
