package com.ev.charging.services.availability.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for charger live availability Redis TTL behavior.
 */
@Data
@ConfigurationProperties(prefix = "availability")
public class AvailabilityProperties {

    private long statusTtlSeconds = 25;
    private long statusJitterSeconds = 5;
}
