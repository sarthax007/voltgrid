package com.ev.charging.services.session.dto;

import java.math.BigDecimal;

public record StopSessionRequest(
        String reason,
        BigDecimal finalEnergyKwh) {
}
