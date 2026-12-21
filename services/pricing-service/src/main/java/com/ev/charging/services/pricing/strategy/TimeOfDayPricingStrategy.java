package com.ev.charging.services.pricing.strategy;

import com.ev.charging.services.pricing.config.PricingProperties;
import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.model.PricingStrategyType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneOffset;

@Component
@RequiredArgsConstructor
public class TimeOfDayPricingStrategy implements PricingStrategy {

    private static final BigDecimal BASELINE = BigDecimal.ONE.setScale(4, RoundingMode.HALF_UP);

    private final PricingProperties properties;

    @Override
    public PricingStrategyType strategyType() {
        return PricingStrategyType.TIME_OF_DAY;
    }

    @Override
    public MultiplierDecision computeMultiplier(TariffSnapshot tariff, PricingQuoteRequest request) {
        Instant ts = request.quoteTime() != null ? request.quoteTime() : Instant.now();
        int hour = ts.atZone(ZoneOffset.UTC).getHour();

        if (isWithinWindow(hour, properties.getPeakStartHour(), properties.getPeakEndHour())) {
            return new MultiplierDecision(
                    properties.getPeakMultiplier().setScale(4, RoundingMode.HALF_UP), false);
        }
        if (isWithinWindow(hour, properties.getOffPeakStartHour(), properties.getOffPeakEndHour())) {
            return new MultiplierDecision(
                    properties.getOffPeakMultiplier().setScale(4, RoundingMode.HALF_UP), false);
        }
        return new MultiplierDecision(BASELINE, false);
    }

    private static boolean isWithinWindow(int hour, int startHour, int endHour) {
        if (startHour == endHour) {
            return false;
        }
        if (startHour < endHour) {
            return hour >= startHour && hour < endHour;
        }
        return hour >= startHour || hour < endHour;
    }
}
