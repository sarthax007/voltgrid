package com.ev.charging.services.reservation.lock;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.TimeoutOptions;
import org.springframework.boot.autoconfigure.data.redis.LettuceClientConfigurationBuilderCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * Configures Redis client timeouts so slot locking falls back quickly to PostgreSQL row locks when Redis is down.
 */
@Configuration
@EnableConfigurationProperties(ReservationLockProperties.class)
public class ReservationRedisConfig {

    @Bean
    public LettuceClientConfigurationBuilderCustomizer reservationLettuceTimeoutCustomizer() {
        return builder -> builder.clientOptions(ClientOptions.builder()
                .socketOptions(SocketOptions.builder()
                        .connectTimeout(Duration.ofMillis(300))
                        .build())
                .timeoutOptions(TimeoutOptions.enabled(Duration.ofMillis(400)))
                .build());
    }
}
