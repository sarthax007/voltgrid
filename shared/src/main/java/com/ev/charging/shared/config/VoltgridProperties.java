package com.ev.charging.shared.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Typed fail-fast platform configuration bound from environment variables.
 * Startup fails immediately with a clear validation error if any required variable is missing.
 */
@Data
@Validated
@ConfigurationProperties(prefix = "voltgrid")
public class VoltgridProperties {

    @NotBlank(message = "Missing required environment variable VOLTGRID_ENV (voltgrid.env)")
    private String env;

    @Valid
    @NotNull
    private Security security = new Security();

    @Valid
    @NotNull
    private Redis redis = new Redis();

    @Valid
    @NotNull
    private Kafka kafka = new Kafka();

    @Data
    public static class Security {
        @NotBlank(message = "Missing required environment variable APP_JWT_SECRET (voltgrid.security.jwt-secret)")
        @Size(min = 32, message = "APP_JWT_SECRET must be at least 32 characters long")
        private String jwtSecret;

        @NotBlank(message = "Missing required environment variable APP_INTERNAL_TOKEN_SECRET "
                + "(voltgrid.security.internal-token-secret)")
        @Size(min = 32, message = "APP_INTERNAL_TOKEN_SECRET must be at least 32 characters long")
        private String internalTokenSecret;
    }

    @Data
    public static class Redis {
        @NotBlank(message = "Missing required environment variable REDIS_HOST (voltgrid.redis.host)")
        private String host;

        @NotNull(message = "Missing required environment variable REDIS_PORT (voltgrid.redis.port)")
        private Integer port;
    }

    @Data
    public static class Kafka {
        @NotBlank(message = "Missing required environment variable KAFKA_BOOTSTRAP_SERVERS "
                + "(voltgrid.kafka.bootstrap-servers)")
        private String bootstrapServers;
    }
}
