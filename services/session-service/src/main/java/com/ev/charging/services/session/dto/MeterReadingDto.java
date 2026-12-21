package com.ev.charging.services.session.dto;

import com.ev.charging.services.session.model.MeterReading;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record MeterReadingDto(
        Long id,
        Long sessionId,
        LocalDateTime ts,
        BigDecimal kwh,
        BigDecimal powerKw,
        BigDecimal voltageV,
        BigDecimal currentA,
        Integer socPercent,
        Long seqNo) {

    public static MeterReadingDto from(MeterReading m) {
        return new MeterReadingDto(
                m.getId(),
                m.getSessionId(),
                m.getTs(),
                m.getKwh(),
                m.getPowerKw(),
                m.getVoltageV(),
                m.getCurrentA(),
                m.getSocPercent(),
                m.getSeqNo());
    }
}
