package com.ev.charging.services.operatoradapter.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "operator-adapter")
public class OperatorAdapterProperties {

    private Simulator simulator = new Simulator();
    private Resilience resilience = new Resilience();

    @Getter
    @Setter
    public static class Simulator {
        private int initialChargers = 120;
        private boolean schedulerEnabled = false;
        private long tickIntervalMs = 5000L;
        private int telemetryStepSeconds = 15;
    }

    @Getter
    @Setter
    public static class Resilience {
        private int slidingWindowSize = 6;
        private int minimumNumberOfCalls = 4;
        private float failureRateThreshold = 50.0f;
        private long waitDurationInOpenStateMs = 10_000L;
        private int permittedCallsInHalfOpenState = 2;
        private long timeoutMs = 800L;
        private int bulkheadMaxConcurrentCalls = 16;
        private long bulkheadMaxWaitMs = 50L;
        private int readRetryMaxAttempts = 2;
        private long readRetryWaitMs = 50L;
    }
}
