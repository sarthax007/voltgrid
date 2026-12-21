package com.ev.charging.services.pricing.strategy;

import com.ev.charging.services.pricing.client.RestClientStationTariffClient;
import com.ev.charging.services.pricing.config.PricingProperties;
import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class PricingStrategiesUnitTest {

    private final PricingProperties props = new PricingProperties();
    private final TariffSnapshot sampleTariff = new TariffSnapshot(
            101L, 5L, 2L, new BigDecimal("18.0000"), new BigDecimal("10.00"),
            new BigDecimal("2.0000"), 10, new BigDecimal("0.1800"), "INR", "TEST", Instant.now());

    @Test
    void flatStrategyAlwaysReturnsUnitMultiplier() {
        FlatPricingStrategy strategy = new FlatPricingStrategy();
        var req = new PricingQuoteRequest(
                101L, 5L, PricingStrategyType.FLAT, new BigDecimal("25"), 0,
                new BigDecimal("0.95"), 40, Instant.now());
        var decision = strategy.computeMultiplier(sampleTariff, req);
        assertThat(decision.multiplier()).isEqualByComparingTo("1.0000");
        assertThat(decision.capped()).isFalse();
    }

    @Test
    void timeOfDayStrategyAppliesPeakOffPeakAndShoulderWindows() {
        TimeOfDayPricingStrategy strategy = new TimeOfDayPricingStrategy(props);

        var peak = strategy.computeMultiplier(sampleTariff, new PricingQuoteRequest(
                101L, 5L, PricingStrategyType.TIME_OF_DAY, null, null, null, null,
                Instant.parse("2026-12-21T19:00:00Z")));
        assertThat(peak.multiplier()).isEqualByComparingTo("1.2500");

        var offPeak = strategy.computeMultiplier(sampleTariff, new PricingQuoteRequest(
                101L, 5L, PricingStrategyType.TIME_OF_DAY, null, null, null, null,
                Instant.parse("2026-12-21T03:00:00Z")));
        assertThat(offPeak.multiplier()).isEqualByComparingTo("0.8500");

        var shoulder = strategy.computeMultiplier(sampleTariff, new PricingQuoteRequest(
                101L, 5L, PricingStrategyType.TIME_OF_DAY, null, null, null, null,
                Instant.parse("2026-12-21T12:00:00Z")));
        assertThat(shoulder.multiplier()).isEqualByComparingTo("1.0000");
    }

    @Test
    void surgeStrategyAppliesDynamicLoadAndCapsAtConfiguredMaxMultiplier() {
        SurgePricingStrategy strategy = new SurgePricingStrategy(props);

        var moderate = strategy.computeMultiplier(sampleTariff, new PricingQuoteRequest(
                101L, 5L, PricingStrategyType.SURGE, null, null,
                new BigDecimal("0.80"), 10, Instant.now()));
        // 1 + (0.80 - 0.70)*1.5 + (10/20)*0.35 = 1 + 0.15 + 0.175 = 1.3250
        assertThat(moderate.multiplier()).isEqualByComparingTo("1.3250");
        assertThat(moderate.capped()).isFalse();

        var extreme = strategy.computeMultiplier(sampleTariff, new PricingQuoteRequest(
                101L, 5L, PricingStrategyType.SURGE, null, null,
                new BigDecimal("1.00"), 100, Instant.now()));
        assertThat(extreme.multiplier()).isEqualByComparingTo("1.7500");
        assertThat(extreme.capped()).isTrue();
    }

    @Test
    void stationTariffClientParsesActiveTariffWithMockRestServiceServer() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        props.getClients().setStationBaseUrl("http://station-svc");

        server.expect(requestTo("http://station-svc/v1/stations/5"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "id": 5,
                          "operatorPk": 7,
                          "pricePerKwh": 16.0,
                          "activeTariff": {
                            "id": 99,
                            "operatorId": 7,
                            "basePricePerKwh": 22.5000,
                            "idleFeePerMin": 3.0000
                          }
                        }
                        """, MediaType.APPLICATION_JSON));

        RestClientStationTariffClient client = new RestClientStationTariffClient(props, builder);
        Optional<TariffSnapshot> snap = client.fetchTariff(101L, 5L);
        assertThat(snap).isPresent();
        assertThat(snap.get().basePricePerKwh()).isEqualByComparingTo("22.5000");
        assertThat(snap.get().idleFeePerMin()).isEqualByComparingTo("3.0000");
        server.verify();
    }
}
