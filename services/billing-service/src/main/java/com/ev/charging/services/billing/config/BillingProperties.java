package com.ev.charging.services.billing.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;

@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "billing")
public class BillingProperties {

    private String currency = "INR";
    private BigDecimal defaultUnitPricePerKwh = new BigDecimal("18.0000");
    private BigDecimal defaultSessionFee = new BigDecimal("10.00");
    private BigDecimal defaultIdleFeePerMin = new BigDecimal("2.0000");
    private int defaultFreeIdleMinutes = 10;
    private BigDecimal defaultGstRate = new BigDecimal("0.1800");
    private BigDecimal defaultCommissionPct = new BigDecimal("0.1000");
    private Clients clients = new Clients();

    @Getter
    @Setter
    public static class Clients {
        private String paymentBaseUrl = "http://localhost:8086";
        private String sessionBaseUrl = "http://localhost:8085";
        private int connectTimeoutMs = 1000;
        private int readTimeoutMs = 2500;
    }
}
