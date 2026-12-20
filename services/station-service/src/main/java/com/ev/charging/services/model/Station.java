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
@Table(name = "stations", schema = "station_schema")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Station {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "external_id", unique = true, nullable = false)
    private String externalId; // e.g., CPO-identifier + station-id

    @Column(nullable = false)
    private String name;

    @Column(name = "address")
    private String address;

    @Column(nullable = false)
    private String geohash; // 4-character geohash for search

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    @Enumerated(EnumType.STRING)
    @Column(name = "connector_type", nullable = false)
    private ConnectorType connectorType;

    @Column(name = "power_kw", nullable = false)
    private int powerKw; // e.g., 50, 150, 350

    @Column(name = "price_per_kwh", nullable = false)
    private double pricePerKwh; // in local currency

    @Column(name = "operator_id", nullable = false)
    private String operatorId; // UUID of the operating company

    @Column(name = "operator_pk")
    private Long operatorPk;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private ConnectorStatus status = ConnectorStatus.AVAILABLE;

    public enum ConnectorType {
        CCS2,
        CCS,
        CHADEMO,
        TYPE_2,
        TESLA,
        J1772
    }

    public enum ConnectorStatus {
        AVAILABLE,
        IN_USE,
        OUT_OF_SERVICE,
        MAINTENANCE
    }
}