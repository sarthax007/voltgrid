package com.ev.charging.services.pricing.service;

import com.ev.charging.services.pricing.config.PricingProperties;
import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.PricingQuoteResponse;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;
import com.ev.charging.services.pricing.strategy.PricingStrategy;
import com.ev.charging.services.pricing.strategy.PricingStrategy.MultiplierDecision;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PricingQuoteService {

    private final TariffCatalogService tariffCatalogService;
    private final PricingProperties properties;
    private final Map<PricingStrategyType, PricingStrategy> strategies;
    private final MeterRegistry meterRegistry;

    public PricingQuoteService(
            TariffCatalogService tariffCatalogService,
            PricingProperties properties,
            List<PricingStrategy> strategyBeans,
            MeterRegistry meterRegistry) {
        this.tariffCatalogService = tariffCatalogService;
        this.properties = properties;
        this.strategies = strategyBeans.stream()
                .collect(Collectors.toUnmodifiableMap(PricingStrategy::strategyType, Function.identity()));
        this.meterRegistry = meterRegistry;
    }

    public PricingQuoteResponse quote(PricingQuoteRequest request) {
        TariffSnapshot tariff = tariffCatalogService.getTariff(request.chargerId(), request.stationId());
        PricingStrategyType requestedType = request.strategy() != null
                ? request.strategy()
                : PricingStrategyType.FLAT;
        PricingStrategy strategy = strategies.get(requestedType);
        if (strategy == null) {
            throw new IllegalArgumentException("Unsupported pricing strategy: " + requestedType);
        }

        MultiplierDecision decision = strategy.computeMultiplier(tariff, request);
        BigDecimal baseUnitPrice = tariff.basePricePerKwh().setScale(4, RoundingMode.HALF_UP);
        BigDecimal multiplier = decision.multiplier().setScale(4, RoundingMode.HALF_UP);
        BigDecimal quotedPricePerKwh = baseUnitPrice.multiply(multiplier).setScale(4, RoundingMode.HALF_UP);

        BigDecimal estimatedKwh = request.estimatedKwh() != null
                ? request.estimatedKwh().setScale(4, RoundingMode.HALF_UP)
                : new BigDecimal("20.0000");
        BigDecimal estimatedEnergyAmount = estimatedKwh.multiply(quotedPricePerKwh)
                .setScale(2, RoundingMode.HALF_UP);

        int requestedIdleMinutes = request.estimatedIdleMinutes() != null ? request.estimatedIdleMinutes() : 0;
        int billableIdleMinutes = Math.max(0, requestedIdleMinutes - tariff.freeIdleMinutes());
        BigDecimal estimatedIdleFee = tariff.idleFeePerMin()
                .multiply(BigDecimal.valueOf(billableIdleMinutes))
                .setScale(2, RoundingMode.HALF_UP);

        BigDecimal sessionFee = tariff.sessionFee().setScale(2, RoundingMode.HALF_UP);
        BigDecimal subtotal = estimatedEnergyAmount.add(sessionFee).add(estimatedIdleFee)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal taxAmount = subtotal.multiply(tariff.gstRate()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = subtotal.add(taxAmount).setScale(2, RoundingMode.HALF_UP);

        Instant now = Instant.now();
        Counter.builder("voltgrid_pricing_quotes_total")
                .tag("strategy", requestedType.name())
                .tag("capped", String.valueOf(decision.capped()))
                .register(meterRegistry)
                .increment();

        return new PricingQuoteResponse(
                "qt_" + UUID.randomUUID(),
                tariff.chargerId(),
                tariff.stationId(),
                tariff.operatorId(),
                requestedType,
                baseUnitPrice,
                multiplier,
                decision.capped(),
                quotedPricePerKwh,
                sessionFee,
                tariff.idleFeePerMin().setScale(4, RoundingMode.HALF_UP),
                tariff.freeIdleMinutes(),
                tariff.gstRate().setScale(4, RoundingMode.HALF_UP),
                estimatedKwh,
                estimatedEnergyAmount,
                estimatedIdleFee,
                subtotal,
                taxAmount,
                total,
                tariff.currency(),
                tariff.source(),
                now,
                now.plusSeconds(properties.getQuoteTtlSeconds()));
    }
}
