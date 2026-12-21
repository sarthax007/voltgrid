package com.ev.charging.services.session.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public record StartSessionRequest(
        Long reservationId,
        Long chargerId,
        String userId,
        @NotBlank String idTag,
        String operatorCode,
        @Positive BigDecimal quotedPricePerKwh) {
}
