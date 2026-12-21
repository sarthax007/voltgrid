package com.ev.charging.services.pricing.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;

@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "pricing")
public class PricingProperties {

    private String currency = "INR";
    private BigDecimal defaultBasePricePerKwh = new BigDecimal("18.0000");
    private BigDecimal defaultSessionFee = new BigDecimal("10.00");
    private BigDecimal defaultIdleFeePerMin = new BigDecimal("2.0000");
    private int defaultFreeIdleMinutes = 10;
    private BigDecimal defaultGstRate = new BigDecimal("0.1800");
    private long quoteTtlSeconds = 900L;
    private int peakStartHour = 17;
    private int peakEndHour = 22;
    private BigDecimal peakMultiplier = new BigDecimal("1.2500");
    private int offPeakStartHour = 0;
    private int offPeakEndHour = 6;
    private BigDecimal offPeakMultiplier = new BigDecimal("0.8500");
    private Surge surge = new Surge();
    private Cache cache = new Cache();
    private Clients clients = new Clients();

    @Getter
    @Setter
    public static class Surge {
        private boolean enabled = true;
        private BigDecimal maxMultiplier = new BigDecimal("1.7500");
        private BigDecimal utilisationThreshold = new BigDecimal("0.7000");
        private int demandReferenceCount = 20;
    }

    @Getter
    @Setter
    public static class Cache {
        private long l1TtlSeconds = 300L;
        private long l1MaxSize = 5000L;
        private long l2TtlSeconds = 60L;
        private long l2JitterSeconds = 15L;
    }

    @Getter
    @Setter
    public static class Clients {
        private String stationBaseUrl = "http://localhost:8082";
        private int connectTimeoutMs = 1000;
        private int readTimeoutMs = 2000;
    }
}
