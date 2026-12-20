package com.ev.charging.services.station;

import com.ev.charging.services.station.dto.StationSearchItemDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.service.StationSeedService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = StationApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "station.seed.enabled=false"
})
class StationGeoSearchAndBenchmarkIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private StationSeedService seedService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void seeds20000ChargersVerifiesFiltersSortingAndMeasuresP95Under300Ms() {
        int seededChargers = seedService.seedChargersIfEmpty(5000, 4);
        assertThat(seededChargers).isGreaterThanOrEqualTo(20000);

        Integer stationCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM station_schema.stations", Integer.class);
        assertThat(stationCount).isGreaterThanOrEqualTo(5000);

        String filteredUrl = "/v1/stations/search?lat=18.5913&lng=73.7389&radiusKm=12.0"
                + "&connector=CCS2&minPowerKw=120&minPrice=12.0&maxPrice=22.0&page=0&size=20";
        ResponseEntity<StationSearchPageDto> filteredResp = restTemplate.getForEntity(
                filteredUrl, StationSearchPageDto.class);
        assertThat(filteredResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        StationSearchPageDto page0 = filteredResp.getBody();
        assertThat(page0).isNotNull();
        assertThat(page0.items()).isNotEmpty();
        assertThat(page0.totalElements()).isGreaterThan(0);

        double prevDistance = -1.0;
        long prevId = -1L;
        for (StationSearchItemDto item : page0.items()) {
            assertThat(item.distanceKm()).isLessThanOrEqualTo(12.0);
            assertThat(item.pricePerKwh()).isBetween(12.0, 22.0);
            assertThat(item.connectors())
                    .anyMatch(c -> "CCS2".equals(c.connectorType()) && c.maxPowerKw() >= 120);
            if (item.distanceKm() == prevDistance) {
                assertThat(item.id()).isGreaterThan(prevId);
            } else {
                assertThat(item.distanceKm()).isGreaterThanOrEqualTo(prevDistance);
            }
            prevDistance = item.distanceKm();
            prevId = item.id();
        }

        if (page0.hasNext()) {
            ResponseEntity<StationSearchPageDto> page1Resp = restTemplate.getForEntity(
                    "/v1/stations/search?lat=18.5913&lng=73.7389&radiusKm=12.0"
                            + "&connector=CCS2&minPowerKw=120&minPrice=12.0&maxPrice=22.0&page=1&size=20",
                    StationSearchPageDto.class);
            assertThat(page1Resp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(page1Resp.getBody()).isNotNull();
            assertThat(page1Resp.getBody().items())
                    .extracting(StationSearchItemDto::id)
                    .doesNotContainAnyElementsOf(
                            page0.items().stream().map(StationSearchItemDto::id).toList());
        }

        String[] queries = {
                "/v1/stations/search?lat=18.5913&lng=73.7389&radiusKm=10.0&connector=CCS2&minPowerKw=60&page=0&size=20",
                "/v1/stations/search?lat=19.0760&lng=72.8777&radiusKm=15.0&minPrice=10.0&maxPrice=25.0&page=0&size=20",
                "/v1/stations/search?lat=12.9716&lng=77.5946&radiusKm=12.0&connector=TYPE_2&page=0&size=20",
                "/v1/stations/search?lat=28.6139&lng=77.2090&radiusKm=20.0&minPowerKw=120&page=0&size=20",
                "/v1/stations/search?lat=17.3850&lng=78.4867&radiusKm=10.0&page=0&size=20"
        };

        for (int w = 0; w < 10; w++) {
            restTemplate.getForEntity(queries[w % queries.length], StationSearchPageDto.class);
        }

        List<Double> latenciesMs = new ArrayList<>(100);
        for (int i = 0; i < 100; i++) {
            String q = queries[i % queries.length];
            long startNs = System.nanoTime();
            ResponseEntity<StationSearchPageDto> r = restTemplate.getForEntity(q, StationSearchPageDto.class);
            long elapsedNs = System.nanoTime() - startNs;
            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
            latenciesMs.add(elapsedNs / 1_000_000.0);
        }

        Collections.sort(latenciesMs);
        double minMs = latenciesMs.getFirst();
        double p50Ms = latenciesMs.get(49);
        double p95Ms = latenciesMs.get(94);
        double p99Ms = latenciesMs.get(98);
        double maxMs = latenciesMs.getLast();

        System.out.printf(
                "BENCHMARK_20K_CHARGERS samples=100 min=%.2fms p50=%.2fms p95=%.2fms p99=%.2fms max=%.2fms%n",
                minMs, p50Ms, p95Ms, p99Ms, maxMs);

        assertThat(p95Ms).isLessThan(300.0);
    }
}
