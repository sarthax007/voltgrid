package com.ev.charging.services.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "payments", schema = "payment_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Payment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "idempotency_key", unique = true, nullable = false)
    private String idempotencyKey;

    @Column(name = "user_id")
    private String userId;

    @Column(name = "reservation_id")
    private Long reservationId;

    @Column(name = "payment_type", nullable = false)
    private String paymentType = "PREAUTH";

    @Column(nullable = false)
    private double amount;

    @Column(name = "authorized_amount")
    private Double authorizedAmount;

    @Column(name = "captured_amount", nullable = false)
    private double capturedAmount = 0.0;

    @Column(name = "refunded_amount", nullable = false)
    private double refundedAmount = 0.0;

    @Column(nullable = false, length = 10)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(name = "transaction_id", length = 64)
    private String transactionId;

    @Column(name = "gateway_ref")
    private String gatewayRef;

    @Column(name = "gateway_mode", nullable = false)
    private String gatewayMode;

    @Column(name = "failure_reason")
    private String failureReason;

    @Column(name = "request_hash", length = 64)
    private String requestHash;

    @Version
    @Column(nullable = false)
    private Long version = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt;

    public static Payment of(String idempotencyKey, double amount, String gatewayMode) {
        Payment payment = new Payment();
        payment.setIdempotencyKey(idempotencyKey);
        payment.setAmount(amount);
        payment.setStatus(PaymentStatus.PENDING);
        payment.setGatewayMode(gatewayMode);
        return payment;
    }

    public enum PaymentStatus {
        PENDING,
        AUTHORIZED,
        CAPTURED,
        COMPLETED,
        FAILED,
        REFUNDED
    }
}
