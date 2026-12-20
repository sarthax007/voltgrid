package com.ev.charging.services.reservation.lock;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Acquires short-lived distributed Redis locks per charger slot (3-minute default TTL,
 * atomic Lua owner-only release) with automatic PostgreSQL row-lock fallback if Redis is unavailable.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlotLockService {

    private static final String LOCK_KEY_PREFIX = "voltgrid:lock:charger:";
    private static final DefaultRedisScript<Long> OWNER_RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    private final ReservationLockProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final JdbcTemplate jdbcTemplate;

    public Optional<SlotLockHandle> tryAcquire(Long chargerId, LocalDateTime startTime, LocalDateTime endTime) {
        return tryAcquire(chargerId, startTime, endTime, Duration.ofSeconds(properties.getTtlSeconds()));
    }

    public Optional<SlotLockHandle> tryAcquire(
            Long chargerId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            Duration ttl) {
        String key = lockKey(chargerId, startTime, endTime);
        String ownerToken = UUID.randomUUID().toString();
        Duration effectiveTtl = ttl != null && !ttl.isNegative() && !ttl.isZero()
                ? ttl
                : Duration.ofSeconds(properties.getTtlSeconds());

        try {
            Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, ownerToken, effectiveTtl);
            if (Boolean.TRUE.equals(acquired)) {
                return Optional.of(new SlotLockHandle(key, ownerToken, SlotLockHandle.LockBackend.REDIS));
            }
            return Optional.empty();
        } catch (Exception ex) {
            log.warn("Redis lock unavailable for key={}; falling back to PostgreSQL row lock: {}",
                    key, ex.getMessage());
            acquireDatabaseRowLock(chargerId);
            return Optional.of(new SlotLockHandle(key, ownerToken, SlotLockHandle.LockBackend.DATABASE_ROW_LOCK));
        }
    }

    /**
     * Releases the Redis lock only if the caller still owns it ({@code ownerToken} matches).
     *
     * @return {@code true} if released by this owner (or DB transaction lock); {@code false} if expired or stolen.
     */
    public boolean release(SlotLockHandle handle) {
        if (handle == null) {
            return false;
        }
        if (handle.backend() == SlotLockHandle.LockBackend.DATABASE_ROW_LOCK) {
            return true;
        }
        try {
            Long deleted = redisTemplate.execute(
                    OWNER_RELEASE_SCRIPT,
                    List.of(handle.lockKey()),
                    handle.ownerToken());
            return deleted != null && deleted == 1L;
        } catch (Exception ex) {
            log.warn("Redis lock release failed for key={}: {}", handle.lockKey(), ex.getMessage());
            return false;
        }
    }

    public void acquireDatabaseRowLock(Long chargerId) {
        jdbcTemplate.update(
                "INSERT INTO reservation_schema.charger_lock_anchors (charger_id) VALUES (?) "
                        + "ON CONFLICT (charger_id) DO NOTHING",
                chargerId);
        jdbcTemplate.queryForObject(
                "SELECT charger_id FROM reservation_schema.charger_lock_anchors WHERE charger_id = ? FOR UPDATE",
                Long.class,
                chargerId);
    }

    public static String lockKey(Long chargerId, LocalDateTime startTime, LocalDateTime endTime) {
        return LOCK_KEY_PREFIX + chargerId + ":" + startTime + ":" + endTime;
    }
}
