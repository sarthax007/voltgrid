package com.ev.charging.services.availability.service;

import com.ev.charging.services.availability.config.AvailabilityProperties;
import com.ev.charging.services.availability.dto.BatchAvailabilityResponse;
import com.ev.charging.services.availability.dto.ChargerAvailabilityDto;
import com.ev.charging.services.availability.dto.ChargerStatusUpdateRequest;
import com.ev.charging.services.availability.model.ChargerAvailabilityStatus;
import com.ev.charging.shared.cache.TtlJitter;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Stores and queries live charger status and free slots in Redis with TTL expiry.
 * Chargers missing or expired from Redis automatically resolve as {@link ChargerAvailabilityStatus#UNKNOWN}.
 */
@Slf4j
@Service
public class AvailabilityService {

    private static final String KEY_PREFIX = "voltgrid:availability:charger:";
    private static final int MAX_BATCH_QUERY_IDS = 500;

    private final AvailabilityProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Counter updatesCounter;
    private final Counter queriesCounter;
    private final Counter unknownCounter;

    public AvailabilityService(
            AvailabilityProperties properties,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            MeterRegistry meterRegistry) {
        this.properties = properties;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.updatesCounter = Counter.builder("voltgrid_availability_updates_total")
                .register(meterRegistry);
        this.queriesCounter = Counter.builder("voltgrid_availability_queries_total")
                .register(meterRegistry);
        this.unknownCounter = Counter.builder("voltgrid_availability_unknown_total")
                .register(meterRegistry);
    }

    public ChargerAvailabilityDto updateStatus(ChargerStatusUpdateRequest request) {
        ChargerAvailabilityDto dto = toDto(request, Instant.now());
        Duration ttl = resolveTtl(request.ttlSeconds());
        String json = serialize(dto);
        redisTemplate.opsForValue().set(redisKey(dto.chargerId()), json, ttl);
        updatesCounter.increment();
        return dto;
    }

    public List<ChargerAvailabilityDto> updateStatusesBatch(List<ChargerStatusUpdateRequest> requests) {
        Instant now = Instant.now();
        List<ChargerAvailabilityDto> results = new ArrayList<>(requests.size());
        List<PendingWrite> writes = new ArrayList<>(requests.size());

        for (ChargerStatusUpdateRequest req : requests) {
            ChargerAvailabilityDto dto = toDto(req, now);
            results.add(dto);
            writes.add(new PendingWrite(
                    redisKey(dto.chargerId()).getBytes(StandardCharsets.UTF_8),
                    serialize(dto).getBytes(StandardCharsets.UTF_8),
                    Math.max(1L, resolveTtl(req.ttlSeconds()).toSeconds())));
        }

        redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (PendingWrite write : writes) {
                connection.stringCommands().setEx(write.keyBytes(), write.ttlSeconds(), write.payloadBytes());
            }
            return null;
        });

        updatesCounter.increment(results.size());
        return results;
    }

    public BatchAvailabilityResponse getBatchAvailability(List<String> rawChargerIds) {
        List<String> chargerIds = normalizeChargerIds(rawChargerIds);
        List<String> keys = chargerIds.stream().map(AvailabilityService::redisKey).toList();
        queriesCounter.increment();

        List<String> rawValues;
        try {
            rawValues = redisTemplate.opsForValue().multiGet(keys);
        } catch (Exception ex) {
            log.warn("Redis unavailable during batch availability query; returning UNKNOWN for {} chargers: {}",
                    chargerIds.size(), ex.getMessage());
            rawValues = null;
        }

        List<ChargerAvailabilityDto> items = new ArrayList<>(chargerIds.size());
        int knownCount = 0;
        int unknownCount = 0;

        for (int i = 0; i < chargerIds.size(); i++) {
            String id = chargerIds.get(i);
            String json = (rawValues != null && i < rawValues.size()) ? rawValues.get(i) : null;
            ChargerAvailabilityDto dto = deserializeOrUnknown(id, json);
            items.add(dto);
            if (dto.status() == ChargerAvailabilityStatus.UNKNOWN) {
                unknownCount++;
            } else {
                knownCount++;
            }
        }

        if (unknownCount > 0) {
            unknownCounter.increment(unknownCount);
        }
        return new BatchAvailabilityResponse(items, chargerIds.size(), knownCount, unknownCount);
    }

    public ChargerAvailabilityDto getSingleAvailability(String chargerId) {
        if (chargerId == null || chargerId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "chargerId must not be blank");
        }
        return getBatchAvailability(List.of(chargerId.trim())).items().getFirst();
    }

    public static String redisKey(String chargerId) {
        return KEY_PREFIX + chargerId;
    }

    private ChargerAvailabilityDto toDto(ChargerStatusUpdateRequest request, Instant now) {
        String id = request.chargerId().trim();
        int freeSlots = request.freeSlots() != null
                ? request.freeSlots()
                : (request.status() == ChargerAvailabilityStatus.AVAILABLE ? 1 : 0);
        boolean stale = request.status() == ChargerAvailabilityStatus.UNKNOWN;
        return new ChargerAvailabilityDto(id, request.status(), freeSlots, now, stale);
    }

    private Duration resolveTtl(Long requestedTtlSeconds) {
        if (requestedTtlSeconds != null) {
            return Duration.ofSeconds(requestedTtlSeconds);
        }
        long base = Math.max(1L, properties.getStatusTtlSeconds());
        long extra = Math.max(0L, properties.getStatusJitterSeconds());
        return TtlJitter.between(Duration.ofSeconds(base), Duration.ofSeconds(base + extra));
    }

    private List<String> normalizeChargerIds(List<String> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "chargerIds query parameter is required");
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String id : rawIds) {
            if (id != null && !id.isBlank()) {
                unique.add(id.trim());
            }
        }
        if (unique.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "chargerIds must contain at least one ID");
        }
        if (unique.size() > MAX_BATCH_QUERY_IDS) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Cannot query more than " + MAX_BATCH_QUERY_IDS + " chargerIds at once");
        }
        return new ArrayList<>(unique);
    }

    private String serialize(ChargerAvailabilityDto dto) {
        try {
            return objectMapper.writeValueAsString(dto);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize charger availability", ex);
        }
    }

    private ChargerAvailabilityDto deserializeOrUnknown(String chargerId, String json) {
        if (json == null || json.isBlank()) {
            return ChargerAvailabilityDto.unknown(chargerId);
        }
        try {
            return objectMapper.readValue(json, ChargerAvailabilityDto.class);
        } catch (JsonProcessingException ex) {
            log.warn("Corrupt availability payload in Redis for chargerId={}; treating as UNKNOWN", chargerId);
            return ChargerAvailabilityDto.unknown(chargerId);
        }
    }

    private record PendingWrite(byte[] keyBytes, byte[] payloadBytes, long ttlSeconds) {
    }
}
