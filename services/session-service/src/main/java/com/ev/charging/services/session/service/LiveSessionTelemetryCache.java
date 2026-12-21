package com.ev.charging.services.session.service;

import com.ev.charging.services.session.config.SessionProperties;
import com.ev.charging.services.session.dto.LiveSessionTelemetryDto;
import com.ev.charging.services.session.model.Session;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;

/**
 * Stores and retrieves latest session energy, power, and cost-so-far in Redis for fast reads,
 * degrading safely to PostgreSQL when Redis is unavailable or empty.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LiveSessionTelemetryCache {

    private static final String KEY_PREFIX = "voltgrid:session:live:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final SessionProperties properties;

    public void put(Session session) {
        LiveSessionTelemetryDto dto = LiveSessionTelemetryDto.fromSession(session, "REDIS");
        try {
            String json = objectMapper.writeValueAsString(dto);
            redisTemplate.opsForValue().set(
                    redisKey(session.getId()),
                    json,
                    Duration.ofSeconds(properties.getRedisTtlSeconds()));
        } catch (Exception ex) {
            log.debug("Unable to update Redis live telemetry for session={}: {}",
                    session.getId(), ex.getMessage());
        }
    }

    public Optional<LiveSessionTelemetryDto> get(Long sessionId) {
        try {
            String json = redisTemplate.opsForValue().get(redisKey(sessionId));
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, LiveSessionTelemetryDto.class));
        } catch (Exception ex) {
            log.debug("Redis live telemetry fallback for session={}: {}", sessionId, ex.getMessage());
            return Optional.empty();
        }
    }

    public static String redisKey(Long sessionId) {
        return KEY_PREFIX + sessionId;
    }
}
