package com.ev.charging.services.station.cache;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration settings for Caffeine (L1) and Redis (L2) station caches.
 */
@Data
@ConfigurationProperties(prefix = "station.cache")
public class StationCacheProperties {

    private long l1MinTtlSeconds = 300;
    private long l1MaxTtlSeconds = 600;
    private long l1MaxSize = 10_000;
    private long searchMinTtlSeconds = 30;
    private long searchMaxTtlSeconds = 60;
}
