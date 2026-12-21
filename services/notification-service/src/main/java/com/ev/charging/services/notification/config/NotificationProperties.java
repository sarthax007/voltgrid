package com.ev.charging.services.notification.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Validated configuration properties for notification channels and ShedLock retry behavior.
 */
@Data
@Validated
@ConfigurationProperties(prefix = "notification")
public class NotificationProperties {

    private Retry retry = new Retry();
    private Channels channels = new Channels();

    @Data
    public static class Retry {
        private boolean enabled;

        @Min(0)
        private long initialDelayMs = 500L;

        @Min(50)
        private long pollMs = 5000L;

        @Min(1)
        private int batchSize = 50;

        @Min(1)
        private int maxRetries = 3;

        @Min(10)
        private long baseBackoffMs = 200L;

        @Min(50)
        private long maxBackoffMs = 30000L;

        @NotBlank
        private String lockAtLeast = "PT2S";
    }

    @Data
    public static class Channels {
        private boolean emailEnabled = true;
        private boolean smsEnabled = true;
        private boolean pushEnabled = true;
        private boolean inAppEnabled = true;
    }
}
