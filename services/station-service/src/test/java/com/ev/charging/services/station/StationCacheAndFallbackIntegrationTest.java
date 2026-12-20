package com.ev.charging.services.station;

import com.ev.charging.services.model.Operator;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.repository.OperatorRepository;
import com.ev.charging.services.repository.StationRepository;
import com.ev.charging.services.station.cache.TwoTierCacheService;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.geo.GeohashUtil;
import com.ev.charging.services.station.service.StationGeoSearchService;
import com.ev.charging.services.station.service.StationManagementService;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest(
        classes = StationApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
@Testcontainers
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "station.seed.enabled=false"
})
class StationCacheAndFallbackIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @Autowired
    private OperatorRepository operatorRepository;

    @SpyBean
    private StationRepository stationRepository;

    @Autowired
    private StationManagementService managementService;

    @Autowired
    private TwoTierCacheService cacheService;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private TestRestTemplate restTemplate;

    private static Long seededStationId;

    private Long ensureSeedStation() {
        if (seededStationId != null) {
            return seededStationId;
        }
        Operator op = new Operator();
        op.setOperatorCode("OP_CACHE_TEST");
        op.setOwnerUserId(701L);
        op.setName("Cache Test Operator");
        op.setApiType(Operator.ApiType.REST);
        op.setCommissionPct(new BigDecimal("10.00"));
        op.setStatus(Operator.OperatorStatus.ACTIVE);
        op = operatorRepository.save(op);

        Station st = new Station();
        st.setExternalId("ST_CACHE_01");
        st.setName("Hinjawadi Cached Hub");
        st.setAddress("Phase 1, Pune");
        st.setLatitude(18.5913);
        st.setLongitude(73.7389);
        st.setGeohash(GeohashUtil.encode(18.5913, 73.7389, 7));
        st.setConnectorType(Station.ConnectorType.CCS2);
        st.setPowerKw(120);
        st.setPricePerKwh(17.5);
        st.setOperatorId(op.getOperatorCode());
        st.setOperatorPk(op.getId());
        st.setActive(true);
        st.setStatus(Station.ConnectorStatus.AVAILABLE);
        seededStationId = stationRepository.save(st).getId();
        return seededStationId;
    }

    @Test
    @Order(1)
    void repeatedReadsServeFromL1AndL2WithSearchTtlBetween30And60Seconds() {
        Long stationId = ensureSeedStation();
        cacheService.evictStation(stationId);
        cacheService.evictAllSearchResults();
        clearInvocations(stationRepository);

        double l1HitsBefore = counterValue("voltgrid_cache_hits_total", TwoTierCacheService.CACHE_STATIONS, "l1");
        double l2HitsBefore = counterValue("voltgrid_cache_hits_total", TwoTierCacheService.CACHE_STATIONS, "l2");

        // 1st read: L1 miss -> L2 miss -> DB load -> fill L2 + L1
        ResponseEntity<StationDetailDto> first = restTemplate.getForEntity(
                "/v1/stations/" + stationId, StationDetailDto.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody()).isNotNull();
        verify(stationRepository, times(1)).findById(stationId);

        // 2nd read: L1 hit -> zero additional DB calls
        ResponseEntity<StationDetailDto> second = restTemplate.getForEntity(
                "/v1/stations/" + stationId, StationDetailDto.class);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(stationRepository, times(1)).findById(stationId);
        assertThat(counterValue("voltgrid_cache_hits_total", TwoTierCacheService.CACHE_STATIONS, "l1"))
                .isGreaterThan(l1HitsBefore);

        // Evict L1 only -> 3rd read hits Redis L2 and refills L1 with zero additional DB calls
        cacheService.evictAllL1(TwoTierCacheService.CACHE_STATIONS);
        ResponseEntity<StationDetailDto> third = restTemplate.getForEntity(
                "/v1/stations/" + stationId, StationDetailDto.class);
        assertThat(third.getStatusCode()).isEqualTo(HttpStatus.OK);
        verify(stationRepository, times(1)).findById(stationId);
        assertThat(counterValue("voltgrid_cache_hits_total", TwoTierCacheService.CACHE_STATIONS, "l2"))
                .isGreaterThan(l2HitsBefore);

        // Geo search L2 cache: verify 30-60s TTL and L2 hit counter increment
        double searchHitsBefore = counterValue("voltgrid_cache_hits_total", TwoTierCacheService.CACHE_SEARCH, "l2");
        String searchUrl = "/v1/stations/search?lat=18.5913&lng=73.7389&radiusKm=5.0&page=0&size=10";
        ResponseEntity<StationSearchPageDto> s1 = restTemplate.getForEntity(searchUrl, StationSearchPageDto.class);
        ResponseEntity<StationSearchPageDto> s2 = restTemplate.getForEntity(searchUrl, StationSearchPageDto.class);
        assertThat(s1.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(s2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(s1.getBody()).isNotNull();
        assertThat(s1.getBody().items()).isNotEmpty();

        assertThat(counterValue("voltgrid_cache_hits_total", TwoTierCacheService.CACHE_SEARCH, "l2"))
                .isGreaterThan(searchHitsBefore);

        List<String> prefixes = GeohashUtil.geohashPrefixesForRadius(18.5913, 73.7389, 5.0);
        String searchKey = StationGeoSearchService.buildSearchCacheKey(
                prefixes, 18.5913, 73.7389, 5.0, null, null, null, null, 0, 10);
        Long ttlSeconds = redisTemplate.getExpire(cacheService.searchRedisKey(searchKey), TimeUnit.SECONDS);
        assertThat(ttlSeconds).isNotNull().isBetween(25L, 60L);

        // Prometheus scrape endpoint exposes hits, misses, and hit ratio
        ResponseEntity<String> prom = restTemplate.getForEntity("/actuator/prometheus", String.class);
        assertThat(prom.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(prom.getBody())
                .contains("voltgrid_cache_hits_total")
                .contains("voltgrid_cache_misses_total")
                .contains("voltgrid_cache_hit_ratio");
    }

    @Test
    @Order(2)
    void stampedeProtectionCausesSingleDatabaseLoadFor500ConcurrentReads() throws Exception {
        Long stationId = ensureSeedStation();
        cacheService.evictStation(stationId);
        clearInvocations(stationRepository);

        int callers = 500;
        CountDownLatch ready = new CountDownLatch(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<StationDetailDto>> futures = new ArrayList<>(callers);

        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < callers; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return managementService.getStationDetail(stationId);
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();

            for (Future<StationDetailDto> future : futures) {
                StationDetailDto dto = future.get(20, TimeUnit.SECONDS);
                assertThat(dto.id()).isEqualTo(stationId);
                assertThat(dto.name()).isEqualTo("Hinjawadi Cached Hub");
            }
        }

        verify(stationRepository, times(1)).findById(stationId);
    }

    @Test
    @Order(3)
    void whenRedisIsStoppedReadsFallBackToDatabaseWithoutErrors() {
        Long stationId = ensureSeedStation();
        cacheService.evictAllL1(TwoTierCacheService.CACHE_STATIONS);
        redis.stop();

        double fallbacksBefore = meterRegistry.find("voltgrid_cache_fallbacks_total")
                .tags("cache", TwoTierCacheService.CACHE_SEARCH)
                .counter()
                .count();

        ResponseEntity<StationDetailDto> detailResp = restTemplate.getForEntity(
                "/v1/stations/" + stationId, StationDetailDto.class);
        assertThat(detailResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(detailResp.getBody()).isNotNull();
        assertThat(detailResp.getBody().id()).isEqualTo(stationId);

        ResponseEntity<StationSearchPageDto> searchResp = restTemplate.getForEntity(
                "/v1/stations/search?lat=18.5913&lng=73.7389&radiusKm=5.0&page=0&size=10",
                StationSearchPageDto.class);
        assertThat(searchResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(searchResp.getBody()).isNotNull();
        assertThat(searchResp.getBody().items()).isNotEmpty();

        double fallbacksAfter = meterRegistry.find("voltgrid_cache_fallbacks_total")
                .tags("cache", TwoTierCacheService.CACHE_SEARCH)
                .counter()
                .count();
        assertThat(fallbacksAfter).isGreaterThan(fallbacksBefore);
    }

    private double counterValue(String name, String cacheName, String tier) {
        var counter = meterRegistry.find(name)
                .tags("cache", cacheName, "tier", tier)
                .counter();
        return counter != null ? counter.count() : 0.0;
    }
}
