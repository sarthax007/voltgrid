package com.ev.charging.services.model;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StationModelTest {

    @Test
    void stationDefaultsActiveAndAvailable() {
        Station station = new Station();
        station.setExternalId("op-1-st-1");
        station.setName("Hinjewadi Hub");
        station.setGeohash("tek2");
        station.setConnectorType(Station.ConnectorType.CCS);

        assertThat(station.isActive()).isTrue();
        assertThat(station.getStatus()).isEqualTo(Station.ConnectorStatus.AVAILABLE);
    }
}
