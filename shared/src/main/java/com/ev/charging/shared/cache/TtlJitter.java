package com.ev.charging.shared.cache;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Computes randomized cache TTL durations to spread expiry windows and avoid synchronized evictions.
 */
public final class TtlJitter {

    private TtlJitter() {
    }

    /**
     * Returns a random duration uniformly sampled from [minTtl, maxTtl] (inclusive of endpoints at millisecond level).
     */
    public static Duration between(Duration minTtl, Duration maxTtl) {
        Objects.requireNonNull(minTtl, "minTtl must not be null");
        Objects.requireNonNull(maxTtl, "maxTtl must not be null");
        long minMs = Math.max(1L, minTtl.toMillis());
        long maxMs = Math.max(minMs, maxTtl.toMillis());
        if (minMs == maxMs) {
            return Duration.ofMillis(minMs);
        }
        long sampledMs = ThreadLocalRandom.current().nextLong(minMs, maxMs + 1L);
        return Duration.ofMillis(sampledMs);
    }

    /**
     * Returns {@code baseTtl} plus a random jitter fraction in {@code [-jitterRatio, +jitterRatio]}.
     */
    public static Duration withSymmetricRatio(Duration baseTtl, double jitterRatio) {
        Objects.requireNonNull(baseTtl, "baseTtl must not be null");
        if (jitterRatio <= 0.0) {
            return baseTtl;
        }
        double boundedRatio = Math.min(0.95, jitterRatio);
        long baseMs = Math.max(1L, baseTtl.toMillis());
        long deltaMs = Math.max(1L, Math.round(baseMs * boundedRatio));
        long minMs = Math.max(1L, baseMs - deltaMs);
        long maxMs = baseMs + deltaMs;
        return Duration.ofMillis(ThreadLocalRandom.current().nextLong(minMs, maxMs + 1L));
    }
}
