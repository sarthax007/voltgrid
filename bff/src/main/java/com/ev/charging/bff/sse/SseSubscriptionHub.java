package com.ev.charging.bff.sse;

import com.ev.charging.bff.config.BffProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe registry managing active {@link SseEmitter} streams for live station status
 * and active charging session telemetry, supporting 1,000+ concurrent streams, periodic
 * heartbeats, logout cleanup, and graceful shutdown.
 */
@Slf4j
@Component
public class SseSubscriptionHub {

    private final BffProperties properties;
    private final ConcurrentHashMap<Long, Set<EmitterRegistration>> stationStreams = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Set<EmitterRegistration>> sessionStreams = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Set<EmitterRegistration>> userStreams = new ConcurrentHashMap<>();
    private final Set<EmitterRegistration> allStreams = ConcurrentHashMap.newKeySet();
    private final AtomicInteger activeStreamCount = new AtomicInteger(0);
    private final Counter eventsSentCounter;

    public SseSubscriptionHub(BffProperties properties, MeterRegistry meterRegistry) {
        this.properties = properties;
        this.eventsSentCounter = Counter.builder("voltgrid_bff_sse_events_sent_total")
                .register(meterRegistry);
        Gauge.builder("voltgrid_bff_sse_active_streams", activeStreamCount, AtomicInteger::get)
                .register(meterRegistry);
    }

    public SseEmitter subscribeStation(Long stationId, String userId) {
        return register("station", stationId, userId, stationStreams);
    }

    public SseEmitter subscribeSession(Long sessionId, String userId) {
        return register("session", sessionId, userId, sessionStreams);
    }

    public void broadcastStationEvent(Long stationId, String eventName, Object payload) {
        if (stationId == null) {
            return;
        }
        broadcast(stationStreams.get(stationId), eventName, payload, false);
    }

    public void broadcastSessionEvent(Long sessionId, String eventName, Object payload, boolean terminal) {
        if (sessionId == null) {
            return;
        }
        broadcast(sessionStreams.get(sessionId), eventName, payload, terminal);
    }

    public void closeForUser(String userId) {
        if (userId == null || userId.isBlank()) {
            return;
        }
        Set<EmitterRegistration> entries = userStreams.get(userId);
        if (entries == null || entries.isEmpty()) {
            return;
        }
        for (EmitterRegistration reg : List.copyOf(entries)) {
            completeAndCleanup(reg);
        }
    }

    public int getActiveStreamCount() {
        return activeStreamCount.get();
    }

    @Scheduled(
            initialDelayString = "${bff.sse.heartbeat-initial-delay-ms:500}",
            fixedDelayString = "${bff.sse.heartbeat-interval-ms:15000}")
    public void sendHeartbeats() {
        if (!properties.getSse().isEnabled() || allStreams.isEmpty()) {
            return;
        }
        for (EmitterRegistration reg : List.copyOf(allStreams)) {
            try {
                reg.emitter().send(SseEmitter.event().comment("heartbeat " + Instant.now()));
            } catch (IOException | IllegalStateException ex) {
                completeAndCleanup(reg);
            }
        }
    }

    @PreDestroy
    public void closeAll() {
        for (EmitterRegistration reg : List.copyOf(allStreams)) {
            completeAndCleanup(reg);
        }
    }

    private SseEmitter register(
            String streamType,
            Long targetId,
            String userId,
            ConcurrentHashMap<Long, Set<EmitterRegistration>> map) {
        SseEmitter emitter = new SseEmitter(properties.getSse().getEmitterTimeoutMs());
        EmitterRegistration reg = new EmitterRegistration(emitter, targetId, userId, map);

        map.computeIfAbsent(targetId, ignored -> ConcurrentHashMap.newKeySet()).add(reg);
        if (userId != null && !userId.isBlank()) {
            userStreams.computeIfAbsent(userId, ignored -> ConcurrentHashMap.newKeySet()).add(reg);
        }
        allStreams.add(reg);
        activeStreamCount.set(allStreams.size());

        emitter.onCompletion(() -> remove(reg));
        emitter.onTimeout(() -> completeAndCleanup(reg));
        emitter.onError(ex -> remove(reg));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of(
                            "streamType", streamType,
                            "targetId", targetId,
                            "connectedAt", Instant.now().toString())));
        } catch (IOException | IllegalStateException ex) {
            completeAndCleanup(reg);
        }
        return emitter;
    }

    private void broadcast(
            Set<EmitterRegistration> entries,
            String eventName,
            Object payload,
            boolean terminal) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        for (EmitterRegistration reg : List.copyOf(entries)) {
            try {
                reg.emitter().send(SseEmitter.event()
                        .name(eventName)
                        .data(payload));
                eventsSentCounter.increment();
                if (terminal) {
                    completeAndCleanup(reg);
                }
            } catch (IOException | IllegalStateException ex) {
                completeAndCleanup(reg);
            }
        }
    }

    private void completeAndCleanup(EmitterRegistration reg) {
        try {
            reg.emitter().complete();
        } catch (Exception ignored) {
            // Already completed/disconnected
        } finally {
            remove(reg);
        }
    }

    private void remove(EmitterRegistration reg) {
        allStreams.remove(reg);
        Set<EmitterRegistration> targetSet = reg.targetMap().get(reg.targetId());
        if (targetSet != null) {
            targetSet.remove(reg);
            if (targetSet.isEmpty()) {
                reg.targetMap().remove(reg.targetId(), targetSet);
            }
        }
        if (reg.userId() != null && !reg.userId().isBlank()) {
            Set<EmitterRegistration> userSet = userStreams.get(reg.userId());
            if (userSet != null) {
                userSet.remove(reg);
                if (userSet.isEmpty()) {
                    userStreams.remove(reg.userId(), userSet);
                }
            }
        }
        activeStreamCount.set(allStreams.size());
    }

    private static final class EmitterRegistration {

        private final SseEmitter emitter;
        private final Long targetId;
        private final String userId;
        private final ConcurrentHashMap<Long, Set<EmitterRegistration>> targetMap;

        private EmitterRegistration(
                SseEmitter emitter,
                Long targetId,
                String userId,
                ConcurrentHashMap<Long, Set<EmitterRegistration>> targetMap) {
            this.emitter = emitter;
            this.targetId = targetId;
            this.userId = userId;
            this.targetMap = targetMap;
        }

        private SseEmitter emitter() {
            return emitter;
        }

        private Long targetId() {
            return targetId;
        }

        private String userId() {
            return userId;
        }

        private ConcurrentHashMap<Long, Set<EmitterRegistration>> targetMap() {
            return targetMap;
        }
    }
}
