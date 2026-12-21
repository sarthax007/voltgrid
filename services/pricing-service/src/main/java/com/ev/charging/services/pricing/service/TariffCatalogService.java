package com.ev.charging.services.pricing.service;

import com.ev.charging.services.pricing.client.StationTariffClient;
import com.ev.charging.services.pricing.config.PricingProperties;
import com.ev.charging.services.pricing.dto.TariffSnapshot;
import com.ev.charging.shared.cache.SingleFlightExecutor;
import com.ev.charging.shared.cache.TtlJitter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Two-tier read-through tariff lookup ({@code L1 Caffeine -> L2 Redis -> station-service / default})
 * with single-flight stampede protection and TTL jitter.
 */
@Slf4j
@Service
public class TariffCatalogService {

    private static final String REDIS_KEY_PREFIX = "voltgrid:pricing:tariff:";

    private final PricingProperties properties;
    private final StationTariffClient stationTariffClient;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Cache<String, TariffSnapshot> l1Cache;
    private final SingleFlightExecutor singleFlight = new SingleFlightExecutor();
    private final Map<Long, TariffSnapshot> localOverrides = new ConcurrentHashMap<>();
    private final Counter l1Hits;
    private final Counter l2Hits;
    private final Counter misses;

    public TariffCatalogService(
            PricingProperties properties,
            StationTariffClient stationTariffClient,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.properties = properties;
        this.stationTariffClient = stationTariffClient;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.l1Cache = Caffeine.newBuilder()
                .maximumSize(properties.getCache().getL1MaxSize())
                .expireAfterWrite(Duration.ofSeconds(properties.getCache().getL1TtlSeconds()))
                .build();
        this.l1Hits = Counter.builder("voltgrid_pricing_cache_hits_total").tag("tier", "l1").register(meterRegistry);
        this.l2Hits = Counter.builder("voltgrid_pricing_cache_hits_total").tag("tier", "l2").register(meterRegistry);
        this.misses = Counter.builder("voltgrid_pricing_cache_misses_total").register(meterRegistry);
    }

    public TariffSnapshot getTariff(Long chargerId, Long stationId) {
        String cacheKey = chargerId + ":" + (stationId != null ? stationId : 0L);

        TariffSnapshot l1 = l1Cache.getIfPresent(cacheKey);
        if (l1 != null) {
            l1Hits.increment();
            return withTier(l1, "L1");
        }

        return singleFlight.execute("TARIFF:" + cacheKey, () -> {
            TariffSnapshot recheck = l1Cache.getIfPresent(cacheKey);
            if (recheck != null) {
                l1Hits.increment();
                return withTier(recheck, "L1");
            }

            TariffSnapshot l2 = readFromRedis(cacheKey);
            if (l2 != null) {
                l2Hits.increment();
                l1Cache.put(cacheKey, l2);
                return withTier(l2, "L2");
            }

            misses.increment();
            TariffSnapshot override = localOverrides.get(chargerId);
            TariffSnapshot loaded = override != null
                    ? override
                    : stationTariffClient.fetchTariff(chargerId, stationId)
                            .orElseGet(() -> defaultTariff(chargerId, stationId));

            l1Cache.put(cacheKey, loaded);
            writeToRedis(cacheKey, loaded);
            return loaded;
        });
    }

    public void putTariffOverride(Long chargerId, TariffSnapshot snapshot) {
        localOverrides.put(chargerId, snapshot);
        evictCharger(chargerId);
    }

    public void evictCharger(Long chargerId) {
        String prefix = chargerId + ":";
        l1Cache.asMap().keySet().removeIf(k -> k.startsWith(prefix));
        try {
            redisTemplate.delete(REDIS_KEY_PREFIX + chargerId + ":0");
        } catch (Exception ex) {
            log.debug("Redis tariff eviction skipped: {}", ex.getMessage());
        }
    }

    private TariffSnapshot readFromRedis(String cacheKey) {
        try {
            String raw = redisTemplate.opsForValue().get(REDIS_KEY_PREFIX + cacheKey);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return objectMapper.readValue(raw, TariffSnapshot.class);
        } catch (Exception ex) {
            log.debug("Redis tariff fallback for key={}: {}", cacheKey, ex.getMessage());
            return null;
        }
    }

    private void writeToRedis(String cacheKey, TariffSnapshot snapshot) {
        try {
            long minSec = properties.getCache().getL2TtlSeconds();
            long maxSec = minSec + properties.getCache().getL2JitterSeconds();
            Duration ttl = TtlJitter.between(Duration.ofSeconds(minSec), Duration.ofSeconds(maxSec));
            redisTemplate.opsForValue().set(
                    REDIS_KEY_PREFIX + cacheKey,
                    objectMapper.writeValueAsString(snapshot),
                    ttl);
        } catch (Exception ex) {
            log.debug("Redis tariff write skipped for key={}: {}", cacheKey, ex.getMessage());
        }
    }

    private TariffSnapshot defaultTariff(Long chargerId, Long stationId) {
        return new TariffSnapshot(
                chargerId,
                stationId,
                1L,
                properties.getDefaultBasePricePerKwh().setScale(4, RoundingMode.HALF_UP),
                properties.getDefaultSessionFee().setScale(2, RoundingMode.HALF_UP),
                properties.getDefaultIdleFeePerMin().setScale(4, RoundingMode.HALF_UP),
                properties.getDefaultFreeIdleMinutes(),
                properties.getDefaultGstRate().setScale(4, RoundingMode.HALF_UP),
                properties.getCurrency(),
                "DEFAULT_FALLBACK",
                Instant.now());
    }

    private static TariffSnapshot withTier(TariffSnapshot src, String tier) {
        return new TariffSnapshot(
                src.chargerId(),
                src.stationId(),
                src.operatorId(),
                src.basePricePerKwh(),
                src.sessionFee(),
                src.idleFeePerMin(),
                src.freeIdleMinutes(),
                src.gstRate(),
                src.currency(),
                tier,
                src.resolvedAt());
    }
}
