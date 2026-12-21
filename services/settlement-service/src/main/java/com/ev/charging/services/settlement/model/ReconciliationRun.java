package com.ev.charging.services.settlement.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Table(name = "reconciliation_runs", schema = "settlement_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ReconciliationRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "ran_at", nullable = false)
    private Instant ranAt = Instant.now();

    @Column(name = "payments_checked", nullable = false)
    private int paymentsChecked;

    @Column(name = "reservations_checked", nullable = false)
    private int reservationsChecked;

    @Column(name = "invoices_checked", nullable = false)
    private int invoicesChecked;

    @Column(name = "discrepancy_count", nullable = false)
    private int discrepancyCount;

    @Column(name = "repaired_count", nullable = false)
    private int repairedCount;

    @Column(name = "alert_triggered", nullable = false)
    private boolean alertTriggered;

    @Column(nullable = false)
    private String status;
}
