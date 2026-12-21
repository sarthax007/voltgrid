package com.ev.charging.services.session.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.SequenceGenerator;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "meter_readings", schema = "session_schema")
@IdClass(MeterReadingId.class)
@Data
@NoArgsConstructor
@AllArgsConstructor
public class MeterReading {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "meter_readings_seq")
    @SequenceGenerator(
            name = "meter_readings_seq",
            sequenceName = "session_schema.meter_readings_id_seq",
            allocationSize = 1)
    private Long id;

    @Id
    @Column(nullable = false)
    private LocalDateTime ts;

    @Column(name = "session_id", nullable = false)
    private Long sessionId;

    @Column(nullable = false, precision = 12, scale = 4)
    private BigDecimal kwh;

    @Column(name = "power_kw", nullable = false, precision = 10, scale = 3)
    private BigDecimal powerKw;

    @Column(name = "seq_no")
    private Long seqNo;

    @Column(name = "voltage_v", nullable = false, precision = 10, scale = 2)
    private BigDecimal voltageV = BigDecimal.ZERO;

    @Column(name = "current_a", nullable = false, precision = 10, scale = 2)
    private BigDecimal currentA = BigDecimal.ZERO;

    @Column(name = "soc_percent", nullable = false)
    private Integer socPercent = 0;
}
