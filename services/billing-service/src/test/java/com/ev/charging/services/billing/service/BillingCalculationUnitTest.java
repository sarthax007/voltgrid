package com.ev.charging.services.billing.service;

import com.ev.charging.services.billing.service.BillingCalculationService.BillingCalculationInput;
import com.ev.charging.services.billing.service.BillingCalculationService.BillingCalculationResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class BillingCalculationUnitTest {

    private final BillingCalculationService calculator = new BillingCalculationService();

    @Test
    void scenario1StandardSessionWithinFreeIdleWindow() {
        // 25.0000 kWh * 18.0000 = 450.00 + 10.00 fee + 0.00 idle (8 <= 10) = 460.00 subtotal
        // tax (18%) = 82.80 -> total = 542.80; commission (10%) = 46.00 -> operator = 414.00
        BillingCalculationResult r = calculator.calculate(new BillingCalculationInput(
                new BigDecimal("25.0000"), new BigDecimal("18.0000"), new BigDecimal("10.00"),
                8, 10, new BigDecimal("2.0000"), new BigDecimal("0.1800"), new BigDecimal("0.1000")));

        assertThat(r.energyAmount()).isEqualByComparingTo("450.00");
        assertThat(r.idleFee()).isEqualByComparingTo("0.00");
        assertThat(r.subtotalAmount()).isEqualByComparingTo("460.00");
        assertThat(r.taxAmount()).isEqualByComparingTo("82.80");
        assertThat(r.totalAmount()).isEqualByComparingTo("542.80");
        assertThat(r.platformFeeAmount()).isEqualByComparingTo("46.00");
        assertThat(r.operatorNetAmount()).isEqualByComparingTo("414.00");
    }

    @Test
    void scenario2OverstayIdleFeeAppliedAboveFreeMinutes() {
        // 15.0000 kWh * 20.0000 = 300.00 + 10.00 + (25 - 10)*2.50 (37.50) = 347.50
        // tax (18%) = 62.55 -> total = 410.05; commission (10%) = 34.75 -> operator = 312.75
        BillingCalculationResult r = calculator.calculate(new BillingCalculationInput(
                new BigDecimal("15.0000"), new BigDecimal("20.0000"), new BigDecimal("10.00"),
                25, 10, new BigDecimal("2.5000"), new BigDecimal("0.1800"), new BigDecimal("0.1000")));

        assertThat(r.billableIdleMinutes()).isEqualTo(15);
        assertThat(r.idleFee()).isEqualByComparingTo("37.50");
        assertThat(r.subtotalAmount()).isEqualByComparingTo("347.50");
        assertThat(r.taxAmount()).isEqualByComparingTo("62.55");
        assertThat(r.totalAmount()).isEqualByComparingTo("410.05");
        assertThat(r.platformFeeAmount()).isEqualByComparingTo("34.75");
        assertThat(r.operatorNetAmount()).isEqualByComparingTo("312.75");
    }

    @Test
    void scenario3FractionalKwhHalfUpRoundingPrecision() {
        // 12.3450 * 21.3750 = 263.874375 -> 263.87 + 0.00 + 0.00 = 263.87
        // tax (18%): 263.87 * 0.18 = 47.4966 -> 47.50; total = 311.37
        // commission (12.5%): 263.87 * 0.125 = 32.98375 -> 32.98; operator = 230.89
        BillingCalculationResult r = calculator.calculate(new BillingCalculationInput(
                new BigDecimal("12.3450"), new BigDecimal("21.3750"), BigDecimal.ZERO,
                0, 10, new BigDecimal("2.0000"), new BigDecimal("0.1800"), new BigDecimal("0.1250")));

        assertThat(r.energyAmount()).isEqualByComparingTo("263.87");
        assertThat(r.taxAmount()).isEqualByComparingTo("47.50");
        assertThat(r.totalAmount()).isEqualByComparingTo("311.37");
        assertThat(r.platformFeeAmount()).isEqualByComparingTo("32.98");
        assertThat(r.operatorNetAmount()).isEqualByComparingTo("230.89");
    }

    @Test
    void scenario4SavedSurgeQuoteHonoredAtCappedRate() {
        // Saved surge quote: 18.0000 * 1.7500 = 31.5000
        // 10.0000 * 31.5000 = 315.00 + 15.00 sessionFee = 330.00
        // tax (18%) = 59.40 -> total = 389.40; commission (15%) = 49.50 -> operator = 280.50
        BillingCalculationResult r = calculator.calculate(new BillingCalculationInput(
                new BigDecimal("10.0000"), new BigDecimal("31.5000"), new BigDecimal("15.00"),
                5, 10, new BigDecimal("2.0000"), new BigDecimal("0.1800"), new BigDecimal("0.1500")));

        assertThat(r.subtotalAmount()).isEqualByComparingTo("330.00");
        assertThat(r.taxAmount()).isEqualByComparingTo("59.40");
        assertThat(r.totalAmount()).isEqualByComparingTo("389.40");
        assertThat(r.platformFeeAmount()).isEqualByComparingTo("49.50");
        assertThat(r.operatorNetAmount()).isEqualByComparingTo("280.50");
    }

    @Test
    void scenario5ZeroEnergySessionStillChargesSessionConnectionFeeAndTax() {
        // 0 kWh -> 0.00 + 10.00 fee = 10.00 subtotal; tax (18%) = 1.80 -> total = 11.80
        // commission (10%) = 1.00 -> operator = 9.00
        BillingCalculationResult r = calculator.calculate(new BillingCalculationInput(
                BigDecimal.ZERO, new BigDecimal("18.0000"), new BigDecimal("10.00"),
                0, 10, new BigDecimal("2.0000"), new BigDecimal("0.1800"), new BigDecimal("0.1000")));

        assertThat(r.energyAmount()).isEqualByComparingTo("0.00");
        assertThat(r.subtotalAmount()).isEqualByComparingTo("10.00");
        assertThat(r.taxAmount()).isEqualByComparingTo("1.80");
        assertThat(r.totalAmount()).isEqualByComparingTo("11.80");
        assertThat(r.platformFeeAmount()).isEqualByComparingTo("1.00");
        assertThat(r.operatorNetAmount()).isEqualByComparingTo("9.00");
    }

    @Test
    void scenario6CommissionAndOperatorShareAlwaysSumExactlyToSubtotal() {
        // 33.3330 * 17.7700 = 592.32741 -> 592.33 + 12.50 + 5.00 idle (2 * 2.50) = 609.83
        // tax (18%): 609.83 * 0.18 = 109.7694 -> 109.77; total = 719.60
        // commission (7.5%): 609.83 * 0.075 = 45.73725 -> 45.74; operator = 564.09
        BillingCalculationResult r = calculator.calculate(new BillingCalculationInput(
                new BigDecimal("33.3330"), new BigDecimal("17.7700"), new BigDecimal("12.50"),
                12, 10, new BigDecimal("2.5000"), new BigDecimal("0.1800"), new BigDecimal("0.0750")));

        assertThat(r.subtotalAmount()).isEqualByComparingTo("609.83");
        assertThat(r.taxAmount()).isEqualByComparingTo("109.77");
        assertThat(r.totalAmount()).isEqualByComparingTo("719.60");
        assertThat(r.platformFeeAmount().add(r.operatorNetAmount())).isEqualByComparingTo(r.subtotalAmount());
    }
}
