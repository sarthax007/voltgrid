package com.ev.charging.services.station.cache;

import com.ev.charging.services.station.dto.OperatorDto;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.dto.TariffDto;
import com.ev.charging.shared.cache.SingleFlightExecutor;
import com.ev.charging.shared.cache.TtlJitter;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Two-tier cache (Caffeine L1 -> Redis L2 -> Database) with single-flight stampede protection,
 * random TTL jitter, Redis outage DB fallback, and Prometheus metrics.
 */
@Slf4j
@Service
public class TwoTierCacheService {

    public static final String CACHE_STATIONS = "station_details";
    public static final String CACHE_OPERATORS = "operator_config";
    public static final String CACHE_TARIFFS = "active_tariffs";
    public static final String CACHE_SEARCH = "station_search";

    private static final String REDIS_PREFIX = "voltgrid:station:";
    private static final String SEARCH_KEY_PREFIX = REDIS_PREFIX + CACHE_SEARCH + ":";

    private final StationCacheProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final SingleFlightExecutor singleFlightExecutor;
    private final MeterRegistry meterRegistry;

    private final Map<String, Cache<String, CacheEntry<?>>> l1Caches = new ConcurrentHashMap<>();
    private final Map<String, CacheStatsMeters> metricsByCache = new ConcurrentHashMap<>();
    private final AtomicLong redisBackoffUntilMs = new AtomicLong(0L);
    private static final long REDIS_ERROR_COOLDOWN_MS = 2_000L;

    public TwoTierCacheService(
            StationCacheProperties properties,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            SingleFlightExecutor singleFlightExecutor,
            MeterRegistry meterRegistry) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.singleFlightExecutor = singleFlightExecutor;
        this.meterRegistry = meterRegistry;

        initL1Cache(CACHE_STATIONS);
        initL1Cache(CACHE_OPERATORS);
        initL1Cache(CACHE_TARIFFS);
        initMeters(CACHE_SEARCH);
    }

    public StationDetailDto getOrLoadStation(Long stationId, Supplier<StationDetailDto> dbLoader) {
        return getTwoTier(CACHE_STATIONS, "id:" + stationId, StationDetailDto.class, dbLoader);
    }

    public OperatorDto getOrLoadOperator(Long operatorId, Supplier<OperatorDto> dbLoader) {
        return getTwoTier(CACHE_OPERATORS, "id:" + operatorId, OperatorDto.class, dbLoader);
    }

    public OperatorDto getOrLoadOperatorByCode(String operatorCode, Supplier<OperatorDto> dbLoader) {
        return getTwoTier(CACHE_OPERATORS, "code:" + operatorCode, OperatorDto.class, dbLoader);
    }

    public List<OperatorDto> getOrLoadAllOperators(Supplier<List<OperatorDto>> dbLoader) {
        OperatorListWrapper wrapper = getTwoTier(
                CACHE_OPERATORS,
                "all",
                OperatorListWrapper.class,
                () -> new OperatorListWrapper(dbLoader.get()));
        return wrapper.items();
    }

    public List<TariffDto> getOrLoadOperatorTariffs(Long operatorId, Supplier<List<TariffDto>> dbLoader) {
        TariffListWrapper wrapper = getTwoTier(
                CACHE_TARIFFS,
                "op:" + operatorId,
                TariffListWrapper.class,
                () -> new TariffListWrapper(dbLoader.get()));
        return wrapper.items();
    }

    public List<TariffDto> getOrLoadStationTariffs(Long stationId, Supplier<List<TariffDto>> dbLoader) {
        TariffListWrapper wrapper = getTwoTier(
                CACHE_TARIFFS,
                "st:" + stationId,
                TariffListWrapper.class,
                () -> new TariffListWrapper(dbLoader.get()));
        return wrapper.items();
    }

    /**
     * Reads geo search results from Redis (L2) with 30-60s jittered TTL and single-flight DB fallback.
     */
    public StationSearchPageDto getOrLoadSearch(String searchKey, Supplier<StationSearchPageDto> dbLoader) {
        CacheStatsMeters meters = metricsByCache.get(CACHE_SEARCH);
        String redisKey = SEARCH_KEY_PREFIX + searchKey;

        StationSearchPageDto l2Hit = readFromRedis(CACHE_SEARCH, redisKey, StationSearchPageDto.class, meters);
        if (l2Hit != null) {
            meters.recordL2Hit();
            return l2Hit;
        }
        meters.recordL2Miss();

        return singleFlightExecutor.execute(CACHE_SEARCH + ":" + searchKey, () -> {
            StationSearchPageDto doubleChecked = readFromRedis(
                    CACHE_SEARCH, redisKey, StationSearchPageDto.class, meters);
            if (doubleChecked != null) {
                meters.recordL2Hit();
                return doubleChecked;
            }
            StationSearchPageDto loaded = dbLoader.get();
            meters.recordDbLoad();
            Duration searchTtl = TtlJitter.between(
                    Duration.ofSeconds(properties.getSearchMinTtlSeconds()),
                    Duration.ofSeconds(properties.getSearchMaxTtlSeconds()));
            writeToRedis(CACHE_SEARCH, redisKey, loaded, searchTtl, meters);
            return loaded;
        });
    }

    public <T> T getTwoTier(String cacheName, String key, Class<T> valueType, Supplier<T> dbLoader) {
        CacheStatsMeters meters = metricsByCache.computeIfAbsent(cacheName, this::initMeters);
        Cache<String, CacheEntry<?>> l1 = l1Caches.get(cacheName);
        String redisKey = REDIS_PREFIX + cacheName + ":" + key;

        T l1Value = readFromL1(l1, key, valueType);
        if (l1Value != null) {
            meters.recordL1Hit();
            return l1Value;
        }
        meters.recordL1Miss();

        T l2Value = readFromRedis(cacheName, redisKey, valueType, meters);
        if (l2Value != null) {
            meters.recordL2Hit();
            putL1(l1, key, l2Value, sampleL1Ttl());
            return l2Value;
        }
        meters.recordL2Miss();

        return singleFlightExecutor.execute(cacheName + ":" + key, () -> {
            T recheckL1 = readFromL1(l1, key, valueType);
            if (recheckL1 != null) {
                meters.recordL1Hit();
                return recheckL1;
            }
            T recheckL2 = readFromRedis(cacheName, redisKey, valueType, meters);
            if (recheckL2 != null) {
                meters.recordL2Hit();
                putL1(l1, key, recheckL2, sampleL1Ttl());
                return recheckL2;
            }

            T loaded = dbLoader.get();
            meters.recordDbLoad();
            if (loaded != null) {
                Duration ttl = sampleL1Ttl();
                writeToRedis(cacheName, redisKey, loaded, ttl, meters);
                putL1(l1, key, loaded, ttl);
            }
            return loaded;
        });
    }

    public void evictStation(Long stationId) {
        if (stationId == null) {
            return;
        }
        String key = "id:" + stationId;
        String tariffKey = "st:" + stationId;
        runAfterCommitOrNow(() -> {
            evictKey(CACHE_STATIONS, key);
            evictKey(CACHE_TARIFFS, tariffKey);
            evictAllSearchResults();
        });
    }

    public void evictOperator(Long operatorId, String operatorCode) {
        runAfterCommitOrNow(() -> {
            if (operatorId != null) {
                evictKey(CACHE_OPERATORS, "id:" + operatorId);
                evictKey(CACHE_TARIFFS, "op:" + operatorId);
            }
            if (operatorCode != null && !operatorCode.isBlank()) {
                evictKey(CACHE_OPERATORS, "code:" + operatorCode);
            }
            evictKey(CACHE_OPERATORS, "all");
            invalidateAllL1Stations();
            evictAllSearchResults();
        });
    }

    public void evictTariffScope(Long operatorId, Long stationId) {
        runAfterCommitOrNow(() -> {
            if (operatorId != null) {
                evictKey(CACHE_TARIFFS, "op:" + operatorId);
            }
            if (stationId != null) {
                evictKey(CACHE_TARIFFS, "st:" + stationId);
                evictKey(CACHE_STATIONS, "id:" + stationId);
            } else {
                invalidateAllL1Stations();
                deleteRedisByPattern(REDIS_PREFIX + CACHE_STATIONS + ":*");
            }
            evictAllSearchResults();
        });
    }

    public void evictAllL1(String cacheName) {
        Cache<String, CacheEntry<?>> l1 = l1Caches.get(cacheName);
        if (l1 != null) {
            l1.invalidateAll();
        }
    }

    /**
     * Clears in-process L1 Caffeine entries when a {@code station.updated} Kafka event arrives
     * from another instance.
     */
    public void evictLocalL1FromEvent(Long stationId, Long operatorId) {
        if (stationId != null) {
            invalidateL1Key(CACHE_STATIONS, "id:" + stationId);
            invalidateL1Key(CACHE_TARIFFS, "st:" + stationId);
        } else {
            evictAllL1(CACHE_STATIONS);
        }
        if (operatorId != null) {
            invalidateL1Key(CACHE_OPERATORS, "id:" + operatorId);
            invalidateL1Key(CACHE_OPERATORS, "all");
            invalidateL1Key(CACHE_TARIFFS, "op:" + operatorId);
            if (stationId == null) {
                evictAllL1(CACHE_STATIONS);
            }
        }
    }

    private void invalidateL1Key(String cacheName, String key) {
        Cache<String, CacheEntry<?>> l1 = l1Caches.get(cacheName);
        if (l1 != null) {
            l1.invalidate(key);
        }
    }

    public void evictAllSearchResults() {
        deleteRedisByPattern(SEARCH_KEY_PREFIX + "*");
    }

    public String searchRedisKey(String searchKey) {
        return SEARCH_KEY_PREFIX + searchKey;
    }

    private void initL1Cache(String cacheName) {
        Cache<String, CacheEntry<?>> cache = Caffeine.newBuilder()
                .maximumSize(properties.getL1MaxSize())
                .recordStats()
                .expireAfter(new Expiry<String, CacheEntry<?>>() {
                    @Override
                    public long expireAfterCreate(String key, CacheEntry<?> entry, long currentTime) {
                        return entry.ttlNanos();
                    }

                    @Override
                    public long expireAfterUpdate(
                            String key,
                            CacheEntry<?> entry,
                            long currentTime,
                            long currentDuration) {
                        return entry.ttlNanos();
                    }

                    @Override
                    public long expireAfterRead(
                            String key,
                            CacheEntry<?> entry,
                            long currentTime,
                            long currentDuration) {
                        return currentDuration;
                    }
                })
                .build();
        l1Caches.put(cacheName, cache);
        CaffeineCacheMetrics.monitor(meterRegistry, cache, "voltgrid_l1_" + cacheName);
        initMeters(cacheName);
    }

    private CacheStatsMeters initMeters(String cacheName) {
        return metricsByCache.computeIfAbsent(cacheName, name -> new CacheStatsMeters(name, meterRegistry));
    }

    private Duration sampleL1Ttl() {
        return TtlJitter.between(
                Duration.ofSeconds(properties.getL1MinTtlSeconds()),
                Duration.ofSeconds(properties.getL1MaxTtlSeconds()));
    }

    private <T> T readFromL1(Cache<String, CacheEntry<?>> l1, String key, Class<T> valueType) {
        if (l1 == null) {
            return null;
        }
        CacheEntry<?> entry = l1.getIfPresent(key);
        if (entry == null || entry.value() == null) {
            return null;
        }
        return valueType.cast(entry.value());
    }

    private <T> void putL1(Cache<String, CacheEntry<?>> l1, String key, T value, Duration ttl) {
        if (l1 != null && value != null) {
            l1.put(key, new CacheEntry<>(value, Math.max(1L, ttl.toNanos())));
        }
    }

    private <T> T readFromRedis(String cacheName, String redisKey, Class<T> type, CacheStatsMeters meters) {
        if (System.currentTimeMillis() < redisBackoffUntilMs.get()) {
            meters.recordFallback();
            return null;
        }
        try {
            String rawJson = redisTemplate.opsForValue().get(redisKey);
            if (rawJson == null || rawJson.isBlank()) {
                return null;
            }
            return objectMapper.readValue(rawJson, type);
        } catch (Exception ex) {
            redisBackoffUntilMs.set(System.currentTimeMillis() + REDIS_ERROR_COOLDOWN_MS);
            meters.recordFallback();
            log.warn("Redis read failed for cache={} key={}; falling back to database: {}",
                    cacheName, redisKey, ex.getMessage());
            return null;
        }
    }

    private void writeToRedis(
            String cacheName,
            String redisKey,
            Object value,
            Duration ttl,
            CacheStatsMeters meters) {
        if (value == null) {
            return;
        }
        if (System.currentTimeMillis() < redisBackoffUntilMs.get()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(value);
            redisTemplate.opsForValue().set(redisKey, json, ttl);
        } catch (Exception ex) {
            redisBackoffUntilMs.set(System.currentTimeMillis() + REDIS_ERROR_COOLDOWN_MS);
            meters.recordFallback();
            log.warn("Redis write failed for cache={} key={}; continuing without L2 cache: {}",
                    cacheName, redisKey, ex.getMessage());
        }
    }

    private void evictKey(String cacheName, String key) {
        Cache<String, CacheEntry<?>> l1 = l1Caches.get(cacheName);
        if (l1 != null) {
            l1.invalidate(key);
        }
        try {
            redisTemplate.delete(REDIS_PREFIX + cacheName + ":" + key);
        } catch (Exception ex) {
            log.warn("Redis delete failed for cache={} key={}: {}", cacheName, key, ex.getMessage());
        }
    }

    private void invalidateAllL1Stations() {
        evictAllL1(CACHE_STATIONS);
    }

    private void deleteRedisByPattern(String pattern) {
        try {
            List<String> keysToDelete = redisTemplate.execute((RedisCallback<List<String>>) connection -> {
                List<String> found = new ArrayList<>();
                ScanOptions options = ScanOptions.scanOptions().match(pattern).count(500).build();
                try (Cursor<byte[]> cursor = connection.keyCommands().scan(options)) {
                    while (cursor.hasNext()) {
                        found.add(new String(cursor.next(), StandardCharsets.UTF_8));
                    }
                }
                return found;
            });
            if (keysToDelete != null && !keysToDelete.isEmpty()) {
                redisTemplate.delete(keysToDelete);
            }
        } catch (Exception ex) {
            log.warn("Redis pattern eviction failed for pattern={}: {}", pattern, ex.getMessage());
        }
    }

    private void runAfterCommitOrNow(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    private record CacheEntry<T>(T value, long ttlNanos) {
    }

    public record OperatorListWrapper(List<OperatorDto> items) {
    }

    public record TariffListWrapper(List<TariffDto> items) {
    }

    private static final class CacheStatsMeters {
        private final Counter l1HitsCounter;
        private final Counter l2HitsCounter;
        private final Counter l1MissesCounter;
        private final Counter l2MissesCounter;
        private final Counter overallMissesCounter;
        private final Counter loadsCounter;
        private final Counter fallbacksCounter;

        private final AtomicLong l1Hits = new AtomicLong();
        private final AtomicLong l2Hits = new AtomicLong();
        private final AtomicLong l1Misses = new AtomicLong();
        private final AtomicLong l2Misses = new AtomicLong();
        private final AtomicLong overallMisses = new AtomicLong();

        private CacheStatsMeters(String cacheName, MeterRegistry registry) {
            this.l1HitsCounter = Counter.builder("voltgrid_cache_hits_total")
                    .tag("cache", cacheName)
                    .tag("tier", "l1")
                    .register(registry);
            this.l2HitsCounter = Counter.builder("voltgrid_cache_hits_total")
                    .tag("cache", cacheName)
                    .tag("tier", "l2")
                    .register(registry);
            this.l1MissesCounter = Counter.builder("voltgrid_cache_misses_total")
                    .tag("cache", cacheName)
                    .tag("tier", "l1")
                    .register(registry);
            this.l2MissesCounter = Counter.builder("voltgrid_cache_misses_total")
                    .tag("cache", cacheName)
                    .tag("tier", "l2")
                    .register(registry);
            this.overallMissesCounter = Counter.builder("voltgrid_cache_misses_total")
                    .tag("cache", cacheName)
                    .tag("tier", "overall")
                    .register(registry);
            this.loadsCounter = Counter.builder("voltgrid_cache_loads_total")
                    .tag("cache", cacheName)
                    .register(registry);
            this.fallbacksCounter = Counter.builder("voltgrid_cache_fallbacks_total")
                    .tag("cache", cacheName)
                    .tag("reason", "redis_error")
                    .register(registry);

            Gauge.builder("voltgrid_cache_hit_ratio", this, CacheStatsMeters::l1HitRatio)
                    .tag("cache", cacheName)
                    .tag("tier", "l1")
                    .register(registry);
            Gauge.builder("voltgrid_cache_hit_ratio", this, CacheStatsMeters::l2HitRatio)
                    .tag("cache", cacheName)
                    .tag("tier", "l2")
                    .register(registry);
            Gauge.builder("voltgrid_cache_hit_ratio", this, CacheStatsMeters::overallHitRatio)
                    .tag("cache", cacheName)
                    .tag("tier", "overall")
                    .register(registry);
        }

        private void recordL1Hit() {
            l1Hits.incrementAndGet();
            l1HitsCounter.increment();
        }

        private void recordL2Hit() {
            l2Hits.incrementAndGet();
            l2HitsCounter.increment();
        }

        private void recordL1Miss() {
            l1Misses.incrementAndGet();
            l1MissesCounter.increment();
        }

        private void recordL2Miss() {
            l2Misses.incrementAndGet();
            l2MissesCounter.increment();
        }

        private void recordDbLoad() {
            overallMisses.incrementAndGet();
            overallMissesCounter.increment();
            loadsCounter.increment();
        }

        private void recordFallback() {
            fallbacksCounter.increment();
        }

        private double l1HitRatio() {
            long total = l1Hits.get() + l1Misses.get();
            return total == 0 ? 0.0 : (double) l1Hits.get() / total;
        }

        private double l2HitRatio() {
            long total = l2Hits.get() + l2Misses.get();
            return total == 0 ? 0.0 : (double) l2Hits.get() / total;
        }

        private double overallHitRatio() {
            long hits = l1Hits.get() + l2Hits.get();
            long total = hits + overallMisses.get();
            return total == 0 ? 0.0 : (double) hits / total;
        }
    }
}
