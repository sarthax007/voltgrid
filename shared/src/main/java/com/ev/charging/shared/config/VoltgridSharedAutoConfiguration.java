package com.ev.charging.shared.config;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Registers shared fail-fast environment properties across all VoltGrid services.
 */
@AutoConfiguration
@EnableConfigurationProperties(VoltgridProperties.class)
public class VoltgridSharedAutoConfiguration {
}
