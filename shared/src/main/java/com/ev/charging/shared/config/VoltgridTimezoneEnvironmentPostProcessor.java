package com.ev.charging.shared.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;

import java.util.TimeZone;

/**
 * Normalizes legacy JVM timezone aliases (such as Asia/Calcutta on Windows)
 * to UTC before JDBC/Flyway connections are opened against PostgreSQL 16.
 */
public class VoltgridTimezoneEnvironmentPostProcessor implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if ("Asia/Calcutta".equals(TimeZone.getDefault().getID())) {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        }
    }
}
