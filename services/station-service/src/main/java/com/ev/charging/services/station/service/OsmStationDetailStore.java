package com.ev.charging.services.station.service;

import com.ev.charging.services.station.dto.StationDetailDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Short-lived two-tier cache (Caffeine + Redis) storing OSM-discovered {@link StationDetailDto}
 * payloads keyed by negative synthetic station ID so clicking any global map pin loads full
 * charger bays and tariff metadata without database writes.
 */
@Slf4j
@Component
public class OsmStationDetailStore {

    private static final String REDIS_KEY_PREFIX = "voltgrid:station:osm_detail:";
    private static final Duration DETAIL_TTL = Duration.ofMinutes(20);

    private final Cache<Long, StationDetailDto> localCache = Caffeine.newBuilder()
            .maximumSize(5000)
            .expireAfterWrite(DETAIL_TTL)
            .build();
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AtomicLong redisBackoffUntilMs = new AtomicLong(0L);

    public OsmStationDetailStore(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public void put(StationDetailDto detail) {
        if (detail == null || detail.id() == null) {
            return;
        }
        localCache.put(detail.id(), detail);
        if (System.currentTimeMillis() < redisBackoffUntilMs.get()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(detail);
            redisTemplate.opsForValue().set(REDIS_KEY_PREFIX + detail.id(), json, DETAIL_TTL);
        } catch (Exception ex) {
            redisBackoffUntilMs.set(System.currentTimeMillis() + 2_000L);
            log.debug("Skipping Redis write for OSM station detail {}: {}", detail.id(), ex.getMessage());
        }
    }

    public Optional<StationDetailDto> get(Long stationId) {
        if (stationId == null) {
            return Optional.empty();
        }
        StationDetailDto local = localCache.getIfPresent(stationId);
        if (local != null) {
            return Optional.of(local);
        }
        if (System.currentTimeMillis() < redisBackoffUntilMs.get()) {
            return Optional.empty();
        }
        try {
            String json = redisTemplate.opsForValue().get(REDIS_KEY_PREFIX + stationId);
            if (json != null && !json.isBlank()) {
                StationDetailDto parsed = objectMapper.readValue(json, StationDetailDto.class);
                localCache.put(stationId, parsed);
                return Optional.of(parsed);
            }
        } catch (Exception ex) {
            redisBackoffUntilMs.set(System.currentTimeMillis() + 2_000L);
            log.debug("Skipping Redis read for OSM station detail {}: {}", stationId, ex.getMessage());
        }
        return Optional.empty();
    }
}
