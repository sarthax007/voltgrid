package com.ev.charging.services.billing.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "invoices", schema = "billing_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Invoice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "invoice_number", nullable = false, unique = true)
    private String invoiceNumber;

    @Column(name = "session_id", nullable = false, unique = true)
    private Long sessionId;

    @Column(name = "reservation_id", nullable = false)
    private Long reservationId = 0L;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "operator_id", nullable = false)
    private Long operatorId = 1L;

    @Column(name = "payment_id")
    private Long paymentId;

    @Column(name = "energy_kwh", nullable = false, precision = 12, scale = 4)
    private BigDecimal energyKwh;

    @Column(name = "unit_price_per_kwh", nullable = false, precision = 10, scale = 4)
    private BigDecimal unitPricePerKwh;

    @Column(name = "energy_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal energyAmount;

    @Column(name = "session_fee", nullable = false, precision = 12, scale = 2)
    private BigDecimal sessionFee;

    @Column(name = "idle_minutes", nullable = false)
    private Integer idleMinutes = 0;

    @Column(name = "free_idle_minutes", nullable = false)
    private Integer freeIdleMinutes = 10;

    @Column(name = "idle_fee_per_min", nullable = false, precision = 10, scale = 4)
    private BigDecimal idleFeePerMin;

    @Column(name = "idle_fee", nullable = false, precision = 12, scale = 2)
    private BigDecimal idleFee;

    @Column(name = "subtotal_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal subtotalAmount;

    @Column(name = "gst_rate", nullable = false, precision = 6, scale = 4)
    private BigDecimal gstRate;

    @Column(name = "tax_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal taxAmount;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal totalAmount;

    @Column(name = "commission_pct", nullable = false, precision = 6, scale = 4)
    private BigDecimal commissionPct;

    @Column(name = "platform_fee_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal platformFeeAmount;

    @Column(name = "operator_net_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal operatorNetAmount;

    @Column(nullable = false)
    private String currency = "INR";

    @Column(name = "settlement_status", nullable = false)
    private String settlementStatus = "PENDING";

    @Column(name = "captured_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal capturedAmount = BigDecimal.ZERO;

    @Column(name = "refunded_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal refundedAmount = BigDecimal.ZERO;

    @Column(name = "pdf_content", nullable = false)
    private byte[] pdfContent;

    @Version
    @Column(nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
