package com.ev.charging.services.operatoradapter.adapter;

import com.ev.charging.services.operatoradapter.model.NormalizedChargerStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OperatorStatusNormalizerTest {

    private final OperatorStatusNormalizer normalizer = new OperatorStatusNormalizer();

    @Test
    void normalizesOcppAndRestPartnerStatusesToCanonicalVoltgridStates() {
        assertThat(normalizer.normalize("Available")).isEqualTo(NormalizedChargerStatus.AVAILABLE);
        assertThat(normalizer.normalize("READY")).isEqualTo(NormalizedChargerStatus.AVAILABLE);
        assertThat(normalizer.normalize("Preparing")).isEqualTo(NormalizedChargerStatus.OCCUPIED);
        assertThat(normalizer.normalize("BUSY")).isEqualTo(NormalizedChargerStatus.OCCUPIED);
        assertThat(normalizer.normalize("Charging")).isEqualTo(NormalizedChargerStatus.CHARGING);
        assertThat(normalizer.normalize("IN_USE")).isEqualTo(NormalizedChargerStatus.CHARGING);
        assertThat(normalizer.normalize("Faulted")).isEqualTo(NormalizedChargerStatus.FAULTED);
        assertThat(normalizer.normalize("ERROR")).isEqualTo(NormalizedChargerStatus.FAULTED);
        assertThat(normalizer.normalize("Unavailable")).isEqualTo(NormalizedChargerStatus.OFFLINE);
        assertThat(normalizer.normalize("DOWN")).isEqualTo(NormalizedChargerStatus.OFFLINE);
        assertThat(normalizer.normalize("anything-unmapped")).isEqualTo(NormalizedChargerStatus.UNKNOWN);
        assertThat(normalizer.normalize(null)).isEqualTo(NormalizedChargerStatus.UNKNOWN);

        assertThat(normalizer.freeSlotsFor(NormalizedChargerStatus.AVAILABLE)).isEqualTo(1);
        assertThat(normalizer.freeSlotsFor(NormalizedChargerStatus.CHARGING)).isZero();
        assertThat(normalizer.freeSlotsFor(NormalizedChargerStatus.UNKNOWN)).isZero();
    }
}
