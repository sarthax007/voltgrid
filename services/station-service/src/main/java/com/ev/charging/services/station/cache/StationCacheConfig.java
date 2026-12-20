package com.ev.charging.services.station.cache;

import com.ev.charging.shared.cache.SingleFlightExecutor;
import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Configures Redis fail-fast timeouts and shared single-flight stampede protection for station caching.
 */
@Configuration
@EnableConfigurationProperties(StationCacheProperties.class)
public class StationCacheConfig {

    @Bean
    public SingleFlightExecutor stationSingleFlightExecutor() {
        return new SingleFlightExecutor();
    }

    @Bean
    public LettuceClientConfigurationBuilderCustomizer stationLettuceTimeoutCustomizer() {
        return builder -> builder.clientOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(Duration.ofMillis(300))
                        .build())
                .timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(400)))
                .build());
    }
}
