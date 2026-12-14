package com.ev.charging.services.model;

import com.ev.charging.shared.model.ErrorBody;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import java.util.UUID;
import java.time.Instant;

@Entity
@Table(name = "stations")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class Station {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    @Column(unique = true, nullable = false)
    private String externalId; // e.g., CPO-identifier + station-id

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String geohash; // 4-character geohash for search

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ConnectorType connectorType;

    @Column(nullable = false)
    private int powerKw; // e.g., 50, 150, 350

    @Column(nullable = false)
    private double pricePerKwh; // in local currency

    @Column(name = "operator_id", nullable = false)
    private String operatorId; // UUID of the operating company

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Enumerated(EnumType.STRING)
    @Column(name = "connector_status")
    private ConnectorStatus status = ConnectorStatus.AVAILABLE;

    public enum ConnectorType {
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