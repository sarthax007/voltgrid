package com.ev.charging.services.pricing.strategy;

import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Component
public class FlatPricingStrategy implements PricingStrategy {

    private static final BigDecimal ONE = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);

    @Override
    public PricingStrategyType strategyType() {
        return PricingStrategyType.FLAT;
    }

    @Override
    public MultiplierDecision computeMultiplier(TariffSnapshot tariff, PricingQuoteRequest request) {
        return new MultiplierDecision(ONE, false);
    }
}
