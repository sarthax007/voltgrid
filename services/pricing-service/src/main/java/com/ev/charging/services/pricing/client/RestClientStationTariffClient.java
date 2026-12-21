package com.ev.charging.services.pricing.client;

import com.ev.charging.services.pricing.config.PricingProperties;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Optional;

@Slf4j
@Component
public class RestClientStationTariffClient implements StationTariffClient {

    private final RestClient stationClient;
    private final PricingProperties properties;

    public RestClientStationTariffClient(PricingProperties properties, RestClient.Builder builder) {
        this.properties = properties;
        this.stationClient = builder
                .clone()
                .baseUrl(properties.getClients().getStationBaseUrl())
                .build();
    }

    @Bean
    static RestClientCustomizer pricingRestClientTimeoutCustomizer(PricingProperties properties) {
        return builder -> {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(properties.getClients().getConnectTimeoutMs());
            rf.setReadTimeout(properties.getClients().getReadTimeoutMs());
            builder.requestFactory(rf);
        };
    }

    @Override
    public Optional<TariffSnapshot> fetchTariff(Long chargerId, Long stationId) {
        if (stationId == null || stationId <= 0) {
            return Optional.empty();
        }
        try {
            StationDetailPayload station = stationClient.get()
                    .uri("/v1/stations/{stationId}", stationId)
                    .retrieve()
                    .body(StationDetailPayload.class);
            if (station == null) {
                return Optional.empty();
            }

            BigDecimal basePerKwh = (station.activeTariff() != null
                    && station.activeTariff().basePricePerKwh() != null)
                    ? station.activeTariff().basePricePerKwh().setScale(4, RoundingMode.HALF_UP)
                    : BigDecimal.valueOf(station.pricePerKwh()).setScale(4, RoundingMode.HALF_UP);
            BigDecimal idlePerMin = (station.activeTariff() != null
                    && station.activeTariff().idleFeePerMin() != null)
                    ? station.activeTariff().idleFeePerMin().setScale(4, RoundingMode.HALF_UP)
                    : properties.getDefaultIdleFeePerMin().setScale(4, RoundingMode.HALF_UP);

            return Optional.of(new TariffSnapshot(
                    chargerId,
                    station.id(),
                    station.operatorPk() != null ? station.operatorPk() : 1L,
                    basePerKwh,
                    properties.getDefaultSessionFee().setScale(2, RoundingMode.HALF_UP),
                    idlePerMin,
                    properties.getDefaultFreeIdleMinutes(),
                    properties.getDefaultGstRate().setScale(4, RoundingMode.HALF_UP),
                    properties.getCurrency(),
                    "STATION_SERVICE",
                    Instant.now()));
        } catch (Exception ex) {
            log.debug("Station tariff lookup fallback for charger={} station={}: {}",
                    chargerId, stationId, ex.getMessage());
            return Optional.empty();
        }
    }

    private record StationDetailPayload(
            Long id,
            Long operatorPk,
            double pricePerKwh,
            TariffPayload activeTariff) {
    }

    private record TariffPayload(
            Long id,
            Long operatorId,
            BigDecimal basePricePerKwh,
            BigDecimal idleFeePerMin) {
    }
}
