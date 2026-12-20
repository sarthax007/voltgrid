package com.ev.charging.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class VoltgridPropertiesTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(VoltgridSharedAutoConfiguration.class));

    @Test
    void bindsAllRequiredPropertiesSuccessfully() {
        contextRunner.withPropertyValues(
                "voltgrid.env=local",
                "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
                "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
                "voltgrid.redis.host=localhost",
                "voltgrid.redis.port=6379",
                "voltgrid.kafka.bootstrap-servers=localhost:9092"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            VoltgridProperties props = context.getBean(VoltgridProperties.class);
            assertThat(props.getEnv()).isEqualTo("local");
            assertThat(props.getRedis().getPort()).isEqualTo(6379);
        });
    }

    @Test
    void failsFastWhenRequiredVariableIsMissing() {
        contextRunner.withPropertyValues(
                "voltgrid.env=",
                "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
                "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
                "voltgrid.redis.host=localhost",
                "voltgrid.redis.port=6379",
                "voltgrid.kafka.bootstrap-servers=localhost:9092"
        ).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .hasStackTraceContaining("VOLTGRID_ENV");
        });
    }
}
