package com.ev.charging.services.pricing.strategy;

import com.ev.charging.services.pricing.config.PricingProperties;
import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Dynamic surge strategy driven by station utilisation and recent 15-minute demand,
 * strictly capped by {@code pricing.surge.max-multiplier}.
 */
@Component
@RequiredArgsConstructor
public class SurgePricingStrategy implements PricingStrategy {

    private static final BigDecimal ONE = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);
    private static final BigDecimal UTIL_SLOPE = new BigDecimal("1.5000");
    private static final BigDecimal DEMAND_WEIGHT = new BigDecimal("0.3500");

    private final PricingProperties properties;

    @Override
    public PricingStrategyType strategyType() {
        return PricingStrategyType.SURGE;
    }

    @Override
    public MultiplierDecision computeMultiplier(TariffSnapshot tariff, PricingQuoteRequest request) {
        if (!properties.getSurge().isEnabled()) {
            return new MultiplierDecision(ONE, false);
        }

        BigDecimal utilisation = request.stationUtilisation() != null
                ? request.stationUtilisation() : BigDecimal.ZERO;
        int demandCount = request.recentDemandCount() != null ? request.recentDemandCount() : 0;

        BigDecimal threshold = properties.getSurge().getUtilisationThreshold();
        BigDecimal excessUtil = utilisation.compareTo(threshold) > 0
                ? utilisation.subtract(threshold)
                : BigDecimal.ZERO;
        BigDecimal utilComponent = excessUtil.multiply(UTIL_SLOPE);

        int refDemand = Math.max(1, properties.getSurge().getDemandReferenceCount());
        BigDecimal demandRatio = BigDecimal.valueOf(demandCount)
                .divide(BigDecimal.valueOf(refDemand), 4, RoundingMode.HALF_UP);
        BigDecimal demandComponent = demandRatio.multiply(DEMAND_WEIGHT);

        BigDecimal uncapped = BigDecimal.ONE.add(utilComponent).add(demandComponent)
                .setScale(4, RoundingMode.HALF_UP);
        if (uncapped.compareTo(BigDecimal.ONE) < 0) {
            uncapped = ONE;
        }

        BigDecimal cap = properties.getSurge().getMaxMultiplier().setScale(4, RoundingMode.HALF_UP);
        if (uncapped.compareTo(cap) > 0) {
            return new MultiplierDecision(cap, true);
        }
        return new MultiplierDecision(uncapped, false);
    }
}
