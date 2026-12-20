package com.ev.charging.services.payment.gateway;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties controlling payment gateway provider, mock mode, timeouts, and webhook verification.
 */
@Data
@Validated
@ConfigurationProperties(prefix = "payment.gateway")
public class PaymentGatewayProperties {

    @NotBlank
    private String provider = "mock";

    @NotBlank
    private String mode = "success";

    @Min(0)
    private long slowDelayMs = 1500;

    @Min(1)
    private long timeoutMs = 800;

    @NotBlank
    private String webhookSecret = "voltgrid-dev-webhook-secret-change-me";
}
