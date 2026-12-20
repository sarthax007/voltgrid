package com.ev.charging.services.station.dto;

import com.ev.charging.services.model.Operator;

import java.math.BigDecimal;
import java.time.Instant;

public record OperatorDto(
        Long id,
        String operatorCode,
        Long ownerUserId,
        String name,
        Operator.ApiType apiType,
        BigDecimal commissionPct,
        Operator.OperatorStatus status,
        Instant createdAt) {

    public static OperatorDto from(Operator op) {
        return new OperatorDto(
                op.getId(),
                op.getOperatorCode(),
                op.getOwnerUserId(),
                op.getName(),
                op.getApiType(),
                op.getCommissionPct(),
                op.getStatus(),
                op.getCreatedAt());
    }
}
