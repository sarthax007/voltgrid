package com.ev.charging.services.pricing;

import com.ev.charging.services.pricing.client.StationTariffClient;
import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.PricingQuoteResponse;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "pricing.surge.max-multiplier=1.7500"
})
class PricingQuoteAndCacheIntegrationTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProps(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @MockBean
    private StationTariffClient stationTariffClient;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void evaluatesCappedSurgeQuoteAndCachesTariffsAcrossL1AndL2() {
        when(stationTariffClient.fetchTariff(501L, 10L)).thenReturn(Optional.of(new TariffSnapshot(
                501L, 10L, 3L,
                new BigDecimal("20.0000"),
                new BigDecimal("10.00"),
                new BigDecimal("2.0000"),
                10,
                new BigDecimal("0.1800"),
                "INR",
                "STATION_SERVICE",
                Instant.now())));

        // First call misses L1/L2 -> calls stationTariffClient once
        ResponseEntity<TariffSnapshot> t1 = restTemplate.getForEntity(
                "/pricing/tariffs/501?stationId=10", TariffSnapshot.class);
        assertThat(t1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(t1.getBody()).isNotNull();
        assertThat(t1.getBody().basePricePerKwh()).isEqualByComparingTo("20.0000");

        // Second call hits L1 Caffeine cache
        ResponseEntity<TariffSnapshot> t2 = restTemplate.getForEntity(
                "/pricing/tariffs/501?stationId=10", TariffSnapshot.class);
        assertThat(t2.getBody()).isNotNull();
        assertThat(t2.getBody().source()).isEqualTo("L1");
        verify(stationTariffClient, times(1)).fetchTariff(501L, 10L);

        // Surge quote at extreme load caps multiplier at 1.7500 -> unit price = 20 * 1.75 = 35.0000
        // 10 kWh * 35.0000 = 350.00 energy + 10.00 fee + (15 - 10)*2.00 idle (10.00) = 370.00 subtotal
        // 18% GST = 66.60 -> total = 436.60
        ResponseEntity<PricingQuoteResponse> quoteResp = restTemplate.postForEntity(
                "/pricing/quote",
                new PricingQuoteRequest(
                        501L, 10L, PricingStrategyType.SURGE,
                        new BigDecimal("10.0000"), 15,
                        new BigDecimal("1.00"), 50, Instant.now()),
                PricingQuoteResponse.class);
        assertThat(quoteResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        PricingQuoteResponse quote = quoteResp.getBody();
        assertThat(quote).isNotNull();
        assertThat(quote.surgeCapped()).isTrue();
        assertThat(quote.multiplier()).isEqualByComparingTo("1.7500");
        assertThat(quote.quotedPricePerKwh()).isEqualByComparingTo("35.0000");
        assertThat(quote.estimatedEnergyAmount()).isEqualByComparingTo("350.00");
        assertThat(quote.estimatedIdleFee()).isEqualByComparingTo("10.00");
        assertThat(quote.subtotalAmount()).isEqualByComparingTo("370.00");
        assertThat(quote.taxAmount()).isEqualByComparingTo("66.60");
        assertThat(quote.totalEstimatedAmount()).isEqualByComparingTo("436.60");
    }
}
