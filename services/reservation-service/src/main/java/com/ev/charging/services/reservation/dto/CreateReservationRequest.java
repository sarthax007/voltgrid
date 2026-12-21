package com.ev.charging.services.reservation.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record CreateReservationRequest(
        @NotNull(message = "chargerId is required")
        Long chargerId,
        @NotBlank(message = "userId is required")
        String userId,
        @NotNull(message = "startTime is required")
        LocalDateTime startTime,
        @NotNull(message = "endTime is required")
        LocalDateTime endTime,
        @DecimalMin(value = "0.00", message = "depositAmount must be >= 0")
        BigDecimal depositAmount,
        @DecimalMin(value = "0.0000", message = "quotedPricePerKwh must be >= 0")
        BigDecimal quotedPricePerKwh,
        Long stationId,
        String currency,
        String paymentMethodToken) {

    public CreateReservationRequest(
            Long chargerId,
            String userId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            BigDecimal depositAmount,
            BigDecimal quotedPricePerKwh) {
        this(chargerId, userId, startTime, endTime, depositAmount, quotedPricePerKwh, null, null, null);
    }
}
