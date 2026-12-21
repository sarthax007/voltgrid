package com.ev.charging.services.settlement.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "settled_sessions", schema = "settlement_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SettledSession {

    @Id
    @Column(name = "session_id")
    private Long sessionId;

    @Column(name = "invoice_id")
    private Long invoiceId;

    @Column(name = "operator_id", nullable = false)
    private Long operatorId;

    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "payment_id")
    private Long paymentId;

    @Column(name = "captured_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal capturedAmount = BigDecimal.ZERO;

    @Column(name = "platform_fee_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal platformFeeAmount = BigDecimal.ZERO;

    @Column(name = "operator_net_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal operatorNetAmount;

    @Column(nullable = false)
    private String currency = "INR";

    @Column(name = "settled_at", nullable = false)
    private Instant settledAt = Instant.now();
}
