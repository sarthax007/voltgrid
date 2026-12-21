package com.ev.charging.services.billing.dto;

import com.ev.charging.services.billing.model.Invoice;

import java.math.BigDecimal;
import java.time.Instant;

public record InvoiceResponse(
        Long invoiceId,
        String invoiceNumber,
        Long sessionId,
        Long reservationId,
        String userId,
        Long operatorId,
        Long paymentId,
        BigDecimal energyKwh,
        BigDecimal unitPricePerKwh,
        BigDecimal energyAmount,
        BigDecimal sessionFee,
        int idleMinutes,
        int freeIdleMinutes,
        BigDecimal idleFeePerMin,
        BigDecimal idleFee,
        BigDecimal subtotalAmount,
        BigDecimal gstRate,
        BigDecimal taxAmount,
        BigDecimal totalAmount,
        BigDecimal commissionPct,
        BigDecimal platformFeeAmount,
        BigDecimal operatorNetAmount,
        String currency,
        String settlementStatus,
        BigDecimal capturedAmount,
        BigDecimal refundedAmount,
        int pdfBytesLength,
        Instant createdAt) {

    public static InvoiceResponse from(Invoice inv) {
        return new InvoiceResponse(
                inv.getId(),
                inv.getInvoiceNumber(),
                inv.getSessionId(),
                inv.getReservationId(),
                inv.getUserId(),
                inv.getOperatorId(),
                inv.getPaymentId(),
                inv.getEnergyKwh(),
                inv.getUnitPricePerKwh(),
                inv.getEnergyAmount(),
                inv.getSessionFee(),
                inv.getIdleMinutes(),
                inv.getFreeIdleMinutes(),
                inv.getIdleFeePerMin(),
                inv.getIdleFee(),
                inv.getSubtotalAmount(),
                inv.getGstRate(),
                inv.getTaxAmount(),
                inv.getTotalAmount(),
                inv.getCommissionPct(),
                inv.getPlatformFeeAmount(),
                inv.getOperatorNetAmount(),
                inv.getCurrency(),
                inv.getSettlementStatus(),
                inv.getCapturedAmount(),
                inv.getRefundedAmount(),
                inv.getPdfContent() != null ? inv.getPdfContent().length : 0,
                inv.getCreatedAt());
    }
}
