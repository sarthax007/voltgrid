package com.ev.charging.bff.ratelimit;

import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.config.BffProperties.RoutePolicy;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Atomic Redis Lua token-bucket rate limiter supporting per-route-group burst capacity,
 * refill rate, {@code Retry-After}, and graceful fail-open behavior when Redis is unavailable.
 */
@Slf4j
@Component
public class RedisTokenBucketRateLimiter {

    public enum RouteGroup {
        AUTH,
        MUTATION,
        READ,
        STREAM
    }

    private static final String TOKEN_BUCKET_LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refill_rate = tonumber(ARGV[2])
            local now_ms = tonumber(ARGV[3])
            local ttl_ms = tonumber(ARGV[4])

            local data = redis.call('HMGET', key, 'tokens', 'last_ms')
            local tokens = tonumber(data[1])
            local last_ms = tonumber(data[2])

            if tokens == nil or last_ms == nil then
                tokens = capacity
                last_ms = now_ms
            else
                local elapsed_sec = math.max(0, (now_ms - last_ms) / 1000.0)
                tokens = math.min(capacity, tokens + (elapsed_sec * refill_rate))
                last_ms = now_ms
            end

            local allowed = 0
            local retry_after = 0
            if tokens >= 1.0 then
                allowed = 1
                tokens = tokens - 1.0
            else
                local missing = 1.0 - tokens
                retry_after = math.max(1, math.ceil(missing / refill_rate))
            end

            redis.call('HSET', key, 'tokens', string.format('%.6f', tokens), 'last_ms', tostring(last_ms))
            redis.call('PEXPIRE', key, ttl_ms)
            return { allowed, math.floor(tokens), retry_after }
            """;

    private final StringRedisTemplate redisTemplate;
    private final BffProperties properties;
    private final DefaultRedisScript<List> script;
    private final Counter rejectedCounter;

    public RedisTokenBucketRateLimiter(
            StringRedisTemplate redisTemplate,
            BffProperties properties,
            MeterRegistry meterRegistry) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.script = new DefaultRedisScript<>();
        this.script.setScriptText(TOKEN_BUCKET_LUA);
        this.script.setResultType(List.class);
        this.rejectedCounter = Counter.builder("voltgrid_bff_rate_limit_rejected_total")
                .register(meterRegistry);
    }

    public RateLimitDecision checkAllowed(RouteGroup routeGroup, String subjectKey) {
        RoutePolicy policy = resolvePolicy(routeGroup);
        if (!properties.getRateLimit().isEnabled()) {
            return new RateLimitDecision(true, policy.getCapacity(), policy.getCapacity(), 0L, routeGroup);
        }

        String redisKey = "voltgrid:rl:" + routeGroup.name().toLowerCase() + ":" + subjectKey;
        long nowMs = Instant.now().toEpochMilli();
        long ttlMs = Math.max(
                5000L,
                (long) Math.ceil((policy.getCapacity() / policy.getRefillTokensPerSecond()) * 2000.0));

        try {
            @SuppressWarnings("unchecked")
            List<Number> result = redisTemplate.execute(
                    script,
                    List.of(redisKey),
                    String.valueOf(policy.getCapacity()),
                    String.valueOf(policy.getRefillTokensPerSecond()),
                    String.valueOf(nowMs),
                    String.valueOf(ttlMs));
            if (result == null || result.size() < 3) {
                return new RateLimitDecision(true, policy.getCapacity(), policy.getCapacity() - 1, 0L, routeGroup);
            }
            boolean allowed = result.get(0).longValue() == 1L;
            long remaining = Math.max(0L, result.get(1).longValue());
            long retryAfter = Math.max(0L, result.get(2).longValue());
            if (!allowed) {
                rejectedCounter.increment();
            }
            return new RateLimitDecision(allowed, policy.getCapacity(), remaining, retryAfter, routeGroup);
        } catch (RuntimeException ex) {
            if (properties.getRateLimit().isFailOpen()) {
                log.warn("Redis rate limiter unavailable (fail-open applied for {}): {}",
                        routeGroup, ex.getMessage());
                return new RateLimitDecision(true, policy.getCapacity(), policy.getCapacity(), 0L, routeGroup);
            }
            throw ex;
        }
    }

    public RoutePolicy resolvePolicy(RouteGroup group) {
        BffProperties.RateLimit cfg = properties.getRateLimit();
        return switch (group) {
            case AUTH -> cfg.getAuthRoute();
            case MUTATION -> cfg.getMutationRoute();
            case READ -> cfg.getReadRoute();
            case STREAM -> cfg.getStreamRoute();
        };
    }

    public record RateLimitDecision(
            boolean allowed,
            long limit,
            long remaining,
            long retryAfterSeconds,
            RouteGroup routeGroup) {
    }
}
