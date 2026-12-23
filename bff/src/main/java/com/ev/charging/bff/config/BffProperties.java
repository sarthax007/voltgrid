package com.ev.charging.bff.config;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Data
@Validated
@ConfigurationProperties(prefix = "bff")
public class BffProperties {

    private Cors cors = new Cors();
    private Auth auth = new Auth();
    private Sse sse = new Sse();
    private RateLimit rateLimit = new RateLimit();
    private Clients clients = new Clients();
    private Routing routing = new Routing();

    @Data
    public static class Cors {
        @NotEmpty
        private List<String> allowedOriginPatterns = List.of("http://localhost:*", "http://127.0.0.1:*");
    }

    @Data
    public static class Auth {
        @NotBlank
        private String accessCookieName = "voltgrid_access";

        @NotBlank
        private String refreshCookieName = "voltgrid_refresh";

        private boolean cookieSecure;

        @NotBlank
        private String cookieSameSite = "Lax";

        @Min(60)
        private long accessCookieMaxAgeSeconds = 900L;

        @Min(60)
        private long refreshCookieMaxAgeSeconds = 604800L;

        private String googleClientId = "";

        @NotBlank
        private String googleJwksUri = "https://www.googleapis.com/oauth2/v3/certs";

        @Min(1)
        private long jwksCacheMinutes = 60L;
    }

    @Data
    public static class Sse {
        private boolean enabled = true;

        @Min(0)
        private long heartbeatInitialDelayMs = 500L;

        @Min(500)
        private long heartbeatIntervalMs = 15000L;

        @Min(1000)
        private long emitterTimeoutMs = 300000L;
    }

    @Data
    public static class RateLimit {
        private boolean enabled = true;
        private boolean failOpen = true;
        private RoutePolicy authRoute = new RoutePolicy(15, 3.0);
        private RoutePolicy mutationRoute = new RoutePolicy(30, 5.0);
        private RoutePolicy readRoute = new RoutePolicy(120, 20.0);
        private RoutePolicy streamRoute = new RoutePolicy(60, 10.0);
    }

    @Data
    public static class RoutePolicy {
        @Min(1)
        private long capacity;

        @DecimalMin("0.01")
        private double refillTokensPerSecond;

        public RoutePolicy() {
        }

        public RoutePolicy(long capacity, double refillTokensPerSecond) {
            this.capacity = capacity;
            this.refillTokensPerSecond = refillTokensPerSecond;
        }
    }

    @Data
    public static class Clients {
        @NotBlank
        private String userBaseUrl = "http://localhost:8081";

        @NotBlank
        private String stationBaseUrl = "http://localhost:8082";

        @NotBlank
        private String availabilityBaseUrl = "http://localhost:8083";

        @NotBlank
        private String reservationBaseUrl = "http://localhost:8084";

        @NotBlank
        private String sessionBaseUrl = "http://localhost:8085";

        @NotBlank
        private String paymentBaseUrl = "http://localhost:8086";

        @NotBlank
        private String billingBaseUrl = "http://localhost:8087";

        @NotBlank
        private String settlementBaseUrl = "http://localhost:8089";

        @NotBlank
        private String operatorAdapterBaseUrl = "http://localhost:8090";

        @NotBlank
        private String notificationBaseUrl = "http://localhost:8091";

        @NotBlank
        private String pricingBaseUrl = "http://localhost:8092";

        @Min(100)
        private int connectTimeoutMs = 2000;

        @Min(100)
        private int readTimeoutMs = 8000;

        @Min(100)
        private long aggregationTimeoutMs = 8500L;
    }

    @Data
    public static class Routing {
        @NotBlank
        private String primaryOsrmBaseUrl = "https://router.project-osrm.org";

        @NotBlank
        private String fallbackOsrmBaseUrl = "https://routing.openstreetmap.de/routed-car";

        @Min(200)
        private int connectTimeoutMs = 1500;

        @Min(500)
        private int readTimeoutMs = 4000;

        @Min(1)
        private long cacheTtlMinutes = 15L;
    }
}
