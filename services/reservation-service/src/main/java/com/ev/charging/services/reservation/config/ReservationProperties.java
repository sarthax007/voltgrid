package com.ev.charging.services.reservation.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

/**
 * Typed settings for reservation orchestration, ShedLock expiry/no-show schedulers,
 * cancellation refund cutoff rules, and downstream service URLs.
 */
@Data
@ConfigurationProperties(prefix = "reservation")
public class ReservationProperties {

    private Orchestration orchestration = new Orchestration();
    private Booking booking = new Booking();
    private Scheduler scheduler = new Scheduler();
    private Cancellation cancellation = new Cancellation();
    private Clients clients = new Clients();

    @Data
    public static class Orchestration {
        private boolean enabled = true;
    }

    @Data
    public static class Booking {
        private long holdTtlSeconds = 180;
        private BigDecimal defaultDepositAmount = new BigDecimal("100.00");
    }

    @Data
    public static class Scheduler {
        private boolean enabled = true;
        private long expiryPollMs = 30_000;
        private long noShowPollMs = 30_000;
        private long noShowGraceMinutes = 15;
        private String lockAtLeast = "PT5S";
    }

    @Data
    public static class Cancellation {
        private long cutoffMinutes = 60;
        private BigDecimal afterCutoffRefundRatio = new BigDecimal("0.50");
    }

    @Data
    public static class Clients {
        private String stationBaseUrl = "http://localhost:8082";
        private String availabilityBaseUrl = "http://localhost:8083";
        private String paymentBaseUrl = "http://localhost:8086";
        private int connectTimeoutMs = 1000;
        private int readTimeoutMs = 2500;
    }
}
