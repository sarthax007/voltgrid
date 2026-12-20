package com.ev.charging.services.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private PaymentStatus status;

    @Column(name = "transaction_id")
    private String transactionId; // From gateway, null if not yet processed

    @Column(name = "gateway_ref")
    private String gatewayRef;

    @Column(name = "gateway_mode", nullable = false)
    private String gatewayMode; // success, failure, slow

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt;

    // Factory method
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
        COMPLETED,
        FAILED,
        REFUNDED
    }
}