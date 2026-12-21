package com.ev.charging.services.pricing.strategy;

import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;

import java.math.BigDecimal;

/**
 * Strategy abstraction for evaluating charging price multipliers with deterministic BigDecimal math.
 */
public interface PricingStrategy {

    PricingStrategyType strategyType();

    MultiplierDecision computeMultiplier(TariffSnapshot tariff, PricingQuoteRequest request);

    record MultiplierDecision(BigDecimal multiplier, boolean capped) {
    }
}
