package com.ev.charging.services.session.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;
import java.time.Duration;

@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "session")
public class SessionProperties {

    private BigDecimal defaultPricePerKwh = new BigDecimal("18.0000");
    private int windowGraceMinutes = 10;
    private long redisTtlSeconds = 7200L;
    private long startingTimeoutSeconds = 60L;
    private Scheduler scheduler = new Scheduler();
    private Clients clients = new Clients();

    @Getter
    @Setter
    public static class Scheduler {
        private boolean enabled = false;
        private long reconcilePollMs = 15_000L;
        private Duration lockAtLeast = Duration.ofSeconds(2);
    }

    @Getter
    @Setter
    public static class Clients {
        private String reservationBaseUrl = "http://localhost:8084";
        private String operatorAdapterBaseUrl = "http://localhost:8090";
        private int connectTimeoutMs = 1000;
        private int readTimeoutMs = 2500;
    }
}
