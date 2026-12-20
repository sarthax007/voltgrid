package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Tariff;

import java.math.BigDecimal;
import java.time.Instant;

public record TariffDto(
        Long id,
        Long operatorId,
        Long stationId,
        Long chargerId,
        BigDecimal basePricePerKwh,
        BigDecimal idleFeePerMin,
        Instant validFrom,
        Instant validTo) {

    public static TariffDto from(Tariff tariff) {
        return new TariffDto(
                tariff.getId(),
                tariff.getOperatorId(),
                tariff.getStationId(),
                tariff.getChargerId(),
                tariff.getBasePricePerKwh(),
                tariff.getIdleFeePerMin(),
                tariff.getValidFrom(),
                tariff.getValidTo());
    }
}
