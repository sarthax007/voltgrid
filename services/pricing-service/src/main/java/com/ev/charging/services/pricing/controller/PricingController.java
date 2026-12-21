package com.ev.charging.services.pricing.controller;

import com.ev.charging.services.pricing.dto.PricingQuoteRequest;
import com.ev.charging.services.pricing.dto.PricingQuoteResponse;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.services.pricing.service.PricingQuoteService;
import com.ev.charging.services.pricing.service.TariffCatalogService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping({"/pricing", "/v1/pricing"})
@RequiredArgsConstructor
public class PricingController {

    private final PricingQuoteService quoteService;
    private final TariffCatalogService tariffCatalogService;

    @PostMapping("/quote")
    public PricingQuoteResponse quote(@Valid @RequestBody PricingQuoteRequest request) {
        return quoteService.quote(request);
    }

    @GetMapping("/tariffs/{chargerId}")
    public TariffSnapshot getTariff(
            @PathVariable Long chargerId,
            @RequestParam(required = false) Long stationId) {
        return tariffCatalogService.getTariff(chargerId, stationId);
    }
}
