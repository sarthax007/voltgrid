package com.ev.charging.services.pricing.client;

import com.ev.charging.services.pricing.dto.TariffSnapshot;

import java.util.Optional;

public interface StationTariffClient {

    Optional<TariffSnapshot> fetchTariff(Long chargerId, Long stationId);
}
