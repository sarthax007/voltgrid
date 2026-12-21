package com.ev.charging.services.settlement.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "settlement")
public class SettlementProperties {

    private String currency = "INR";
    private Reconciliation reconciliation = new Reconciliation();
    private Scheduler scheduler = new Scheduler();
    private Clients clients = new Clients();

    @Getter
    @Setter
    public static class Reconciliation {
        private int alertThreshold = 1;
        private boolean autoRepair = true;
    }

    @Getter
    @Setter
    public static class Scheduler {
        private boolean enabled = false;
        private long initialDelayMs = 500L;
        private long reconciliationPollMs = 60_000L;
        private String lockAtLeast = "PT2S";
    }

    @Getter
    @Setter
    public static class Clients {
        private String ledgerBaseUrl = "http://localhost:8088";
        private String paymentBaseUrl = "http://localhost:8086";
        private String reservationBaseUrl = "http://localhost:8084";
        private String billingBaseUrl = "http://localhost:8087";
        private int connectTimeoutMs = 1000;
        private int readTimeoutMs = 2500;
    }
}
