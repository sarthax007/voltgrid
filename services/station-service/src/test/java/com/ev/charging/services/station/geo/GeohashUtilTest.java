package com.ev.charging.services.station.geo;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class GeohashUtilTest {

    @Test
    void encodesConsistentGeohashAndPrefixes() {
        String hash = GeohashUtil.encode(18.5913, 73.7389, 7);
        assertThat(hash).hasSize(7);
        assertThat(hash).startsWith("tek");

        List<String> prefixes = GeohashUtil.geohashPrefixesForRadius(18.5913, 73.7389, 10.0);
        assertThat(prefixes).isNotEmpty();
        assertThat(prefixes).contains(hash.substring(0, 4));
    }

    @Test
    void computesAccurateHaversineDistance() {
        double samePoint = GeohashUtil.haversineKm(18.5913, 73.7389, 18.5913, 73.7389);
        assertThat(samePoint).isCloseTo(0.0, within(0.001));

        // Pune Hinjewadi to Shivajinagar (~13-16 km)
        double puneCross = GeohashUtil.haversineKm(18.5913, 73.7389, 18.5308, 73.8475);
        assertThat(puneCross).isBetween(12.0, 15.0);
    }
}
