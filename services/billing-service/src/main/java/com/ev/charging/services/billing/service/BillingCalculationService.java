package com.ev.charging.services.billing.service;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Pure BigDecimal billing calculator using fixed {@link RoundingMode#HALF_UP}:
 * scale 4 for unit rates and scale 2 for all monetary totals.
 */
@Service
public class BillingCalculationService {

    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    public BillingCalculationResult calculate(BillingCalculationInput in) {
        BigDecimal energyKwh = nonNegative(in.energyKwh()).setScale(4, ROUNDING);
        BigDecimal unitPrice = nonNegative(in.unitPricePerKwh()).setScale(4, ROUNDING);
        BigDecimal sessionFee = nonNegative(in.sessionFee()).setScale(2, ROUNDING);
        int idleMin = Math.max(0, in.idleMinutes());
        int freeMin = Math.max(0, in.freeIdleMinutes());
        int billableIdle = Math.max(0, idleMin - freeMin);
        BigDecimal idleRate = nonNegative(in.idleFeePerMin()).setScale(4, ROUNDING);
        BigDecimal gstRate = nonNegative(in.gstRate()).setScale(4, ROUNDING);
        BigDecimal commissionPct = nonNegative(in.commissionPct()).setScale(4, ROUNDING);

        BigDecimal energyAmount = energyKwh.multiply(unitPrice).setScale(2, ROUNDING);
        BigDecimal idleFee = idleRate.multiply(BigDecimal.valueOf(billableIdle)).setScale(2, ROUNDING);
        BigDecimal subtotalAmount = energyAmount.add(sessionFee).add(idleFee).setScale(2, ROUNDING);
        BigDecimal taxAmount = subtotalAmount.multiply(gstRate).setScale(2, ROUNDING);
        BigDecimal totalAmount = subtotalAmount.add(taxAmount).setScale(2, ROUNDING);
        BigDecimal platformFeeAmount = subtotalAmount.multiply(commissionPct).setScale(2, ROUNDING);
        BigDecimal operatorNetAmount = subtotalAmount.subtract(platformFeeAmount).setScale(2, ROUNDING);

        return new BillingCalculationResult(
                energyKwh,
                unitPrice,
                energyAmount,
                sessionFee,
                idleMin,
                freeMin,
                billableIdle,
                idleRate,
                idleFee,
                subtotalAmount,
                gstRate,
                taxAmount,
                totalAmount,
                commissionPct,
                platformFeeAmount,
                operatorNetAmount);
    }

    private static BigDecimal nonNegative(BigDecimal val) {
        if (val == null || val.signum() < 0) {
            return BigDecimal.ZERO;
        }
        return val;
    }

    public record BillingCalculationInput(
            BigDecimal energyKwh,
            BigDecimal unitPricePerKwh,
            BigDecimal sessionFee,
            int idleMinutes,
            int freeIdleMinutes,
            BigDecimal idleFeePerMin,
            BigDecimal gstRate,
            BigDecimal commissionPct) {
    }

    public record BillingCalculationResult(
            BigDecimal energyKwh,
            BigDecimal unitPricePerKwh,
            BigDecimal energyAmount,
            BigDecimal sessionFee,
            int idleMinutes,
            int freeIdleMinutes,
            int billableIdleMinutes,
            BigDecimal idleFeePerMin,
            BigDecimal idleFee,
            BigDecimal subtotalAmount,
            BigDecimal gstRate,
            BigDecimal taxAmount,
            BigDecimal totalAmount,
            BigDecimal commissionPct,
            BigDecimal platformFeeAmount,
            BigDecimal operatorNetAmount) {
    }
}
