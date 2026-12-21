package com.ev.charging.services.operatoradapter.service;

import com.ev.charging.services.operatoradapter.adapter.OperatorAdapter;
import com.ev.charging.services.operatoradapter.adapter.OperatorAdapterRegistry;
import com.ev.charging.services.operatoradapter.config.OperatorAdapterProperties;
import com.ev.charging.services.operatoradapter.dto.OperatorHealthSummaryDto;
import com.ev.charging.services.operatoradapter.exception.OperatorCommunicationException;
import com.ev.charging.services.operatoradapter.kafka.OperatorEventPublisher;
import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.NormalizedChargerStatus;
import com.ev.charging.services.operatoradapter.model.StartSessionCommand;
import com.ev.charging.services.operatoradapter.model.StartSessionResult;
import com.ev.charging.services.operatoradapter.model.StopSessionCommand;
import com.ev.charging.services.operatoradapter.model.StopSessionResult;
import com.ev.charging.services.operatoradapter.simulator.ChargerSimulatorEngine;
import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.bulkhead.BulkheadFullException;
import io.github.resilience4j.bulkhead.BulkheadRegistry;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryConfig;
import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterConfig;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

/**
 * Wraps each {@link OperatorAdapter} behind independent per-operator Resilience4j CircuitBreaker,
 * TimeLimiter, Bulkhead, dedicated ExecutorService, and read Retry policies.
 * Opening one operator's circuit isolates other operators and flips its chargers to UNKNOWN.
 */
@Slf4j
@Service
public class ResilientOperatorGateway {

    private final OperatorAdapterRegistry adapterRegistry;
    private final ChargerSimulatorEngine simulatorEngine;
    private final OperatorEventPublisher eventPublisher;
    private final OperatorAdapterProperties properties;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final BulkheadRegistry bulkheadRegistry;
    private final TimeLimiterRegistry timeLimiterRegistry;
    private final RetryRegistry retryRegistry;
    private final MeterRegistry meterRegistry;

    private final Map<String, ExecutorService> operatorExecutors = new ConcurrentHashMap<>();

    public ResilientOperatorGateway(
            OperatorAdapterRegistry adapterRegistry,
            ChargerSimulatorEngine simulatorEngine,
            OperatorEventPublisher eventPublisher,
            OperatorAdapterProperties properties,
            CircuitBreakerRegistry circuitBreakerRegistry,
            BulkheadRegistry bulkheadRegistry,
            TimeLimiterRegistry timeLimiterRegistry,
            RetryRegistry retryRegistry,
            MeterRegistry meterRegistry) {
        this.adapterRegistry = adapterRegistry;
        this.simulatorEngine = simulatorEngine;
        this.eventPublisher = eventPublisher;
        this.properties = properties;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.bulkheadRegistry = bulkheadRegistry;
        this.timeLimiterRegistry = timeLimiterRegistry;
        this.retryRegistry = retryRegistry;
        this.meterRegistry = meterRegistry;
    }

    @PostConstruct
    public void registerOperatorPolicies() {
        for (OperatorAdapter adapter : adapterRegistry.allAdapters()) {
            ensureOperatorResilience(adapter.operatorCode());
        }
    }

    @PreDestroy
    public void shutdownExecutors() {
        operatorExecutors.values().forEach(ExecutorService::shutdownNow);
    }

    public StartSessionResult startSession(StartSessionCommand command) {
        String opCode = simulatorEngine.resolveOperatorCode(command.chargerId(), command.operatorCode());
        OperatorAdapter adapter = adapterRegistry.getRequired(opCode);
        try {
            StartSessionResult result = executeWithResilience(
                    opCode, false, () -> adapter.startSession(command));
            recordCommandOutcome(opCode, "start", result.accepted() ? "accepted" : "rejected");
            return result;
        } catch (Exception ex) {
            recordCommandOutcome(opCode, "start", "fallback");
            String reason = classifyFailure(ex);
            eventPublisher.publishCommandFailed(
                    opCode, command.chargerId(), command.sessionId(), "START_SESSION", reason, command.traceId());
            return new StartSessionResult(
                    false,
                    true,
                    opCode,
                    adapter.protocol(),
                    command.chargerId(),
                    command.sessionId(),
                    null,
                    NormalizedChargerStatus.UNKNOWN,
                    "Operator unavailable (" + reason + "); safe fallback triggered",
                    command.traceId(),
                    Instant.now());
        }
    }

    public StopSessionResult stopSession(StopSessionCommand command) {
        String opCode = simulatorEngine.resolveOperatorCode(command.chargerId(), command.operatorCode());
        OperatorAdapter adapter = adapterRegistry.getRequired(opCode);
        try {
            StopSessionResult result = executeWithResilience(
                    opCode, false, () -> adapter.stopSession(command));
            recordCommandOutcome(opCode, "stop", result.accepted() ? "accepted" : "rejected");
            return result;
        } catch (Exception ex) {
            recordCommandOutcome(opCode, "stop", "fallback");
            String reason = classifyFailure(ex);
            eventPublisher.publishCommandFailed(
                    opCode, command.chargerId(), command.sessionId(), "STOP_SESSION", reason, command.traceId());
            return new StopSessionResult(
                    false,
                    true,
                    opCode,
                    adapter.protocol(),
                    command.chargerId(),
                    command.sessionId(),
                    command.operatorSessionRef(),
                    0.0,
                    NormalizedChargerStatus.UNKNOWN,
                    "Operator unavailable (" + reason + "); safe fallback triggered",
                    command.traceId(),
                    Instant.now());
        }
    }

    public ChargerStatusSnapshot getChargerStatus(String chargerId, String requestedOperatorCode, String traceId) {
        String opCode = simulatorEngine.resolveOperatorCode(chargerId, requestedOperatorCode);
        OperatorAdapter adapter = adapterRegistry.getRequired(opCode);
        try {
            ChargerStatusSnapshot snapshot = executeWithResilience(
                    opCode, true, () -> adapter.getChargerStatus(chargerId));
            recordCommandOutcome(opCode, "status", "success");
            return snapshot;
        } catch (Exception ex) {
            recordCommandOutcome(opCode, "status", "unknown_fallback");
            ChargerStatusSnapshot fallbackSnapshot = new ChargerStatusSnapshot(
                    chargerId,
                    1L,
                    opCode,
                    adapter.protocol(),
                    NormalizedChargerStatus.UNKNOWN,
                    0,
                    "CIRCUIT_OPEN_OR_UNAVAILABLE",
                    0.0,
                    0.0,
                    Instant.now());
            eventPublisher.publishChargerStatus(fallbackSnapshot, traceId);
            return fallbackSnapshot;
        }
    }

    public MeterReadingSnapshot fetchMeterReadings(Long sessionId, String chargerId, String requestedOperatorCode) {
        String opCode = simulatorEngine.resolveOperatorCode(chargerId, requestedOperatorCode);
        OperatorAdapter adapter = adapterRegistry.getRequired(opCode);
        try {
            MeterReadingSnapshot snapshot = executeWithResilience(
                    opCode, true, () -> adapter.fetchMeterReadings(sessionId, chargerId));
            recordCommandOutcome(opCode, "meter", "success");
            return snapshot;
        } catch (Exception ex) {
            recordCommandOutcome(opCode, "meter", "fallback");
            throw new OperatorCommunicationException(opCode, "Failed to read meter values: " + classifyFailure(ex), ex);
        }
    }

    public List<OperatorHealthSummaryDto> getOperatorHealthSummaries() {
        return adapterRegistry.allAdapters().stream()
                .sorted(Comparator.comparing(OperatorAdapter::operatorCode))
                .map(adapter -> {
                    String opCode = adapter.operatorCode();
                    String name = resourceName(opCode);
                    CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(name);
                    Bulkhead bh = bulkheadRegistry.bulkhead(name);
                    int chargerCount = simulatorEngine.listChargers(opCode, null, 0).size();
                    return new OperatorHealthSummaryDto(
                            opCode,
                            adapter.protocol(),
                            simulatorEngine.getBehavior(opCode).getMode(),
                            cb.getState().name(),
                            cb.getMetrics().getFailureRate(),
                            cb.getMetrics().getNumberOfBufferedCalls(),
                            bh.getMetrics().getAvailableConcurrentCalls(),
                            chargerCount);
                })
                .toList();
    }

    public void resetResilienceStates() {
        for (OperatorAdapter adapter : adapterRegistry.allAdapters()) {
            String name = resourceName(adapter.operatorCode());
            circuitBreakerRegistry.circuitBreaker(name).reset();
        }
    }

    private <T> T executeWithResilience(String operatorCode, boolean allowReadRetry, Supplier<T> supplier)
            throws Exception {
        String name = resourceName(operatorCode);
        ensureOperatorResilience(operatorCode);

        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(name);
        TimeLimiter timeLimiter = timeLimiterRegistry.timeLimiter(name);
        Bulkhead bulkhead = bulkheadRegistry.bulkhead(name);
        Retry retry = retryRegistry.retry(name);
        ExecutorService executor = operatorExecutors.get(operatorCode);

        Supplier<T> guarded = () -> {
            try {
                return cb.executeCallable(() -> bulkhead.executeCallable(() ->
                        timeLimiter.executeFutureSupplier(() ->
                                CompletableFuture.supplyAsync(supplier, executor))));
            } catch (RuntimeException rex) {
                throw rex;
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        };

        if (allowReadRetry) {
            return retry.executeSupplier(guarded);
        }
        return guarded.get();
    }

    private void ensureOperatorResilience(String operatorCode) {
        String name = resourceName(operatorCode);
        OperatorAdapterProperties.Resilience cfg = properties.getResilience();

        operatorExecutors.computeIfAbsent(operatorCode, code -> Executors.newFixedThreadPool(
                Math.max(2, cfg.getBulkheadMaxConcurrentCalls()),
                runnable -> {
                    Thread t = new Thread(runnable, "op-exec-" + code);
                    t.setDaemon(true);
                    return t;
                }));

        CircuitBreakerConfig cbConfig = CircuitBreakerConfig.custom()
                .slidingWindowSize(cfg.getSlidingWindowSize())
                .minimumNumberOfCalls(cfg.getMinimumNumberOfCalls())
                .failureRateThreshold(cfg.getFailureRateThreshold())
                .waitDurationInOpenState(Duration.ofMillis(cfg.getWaitDurationInOpenStateMs()))
                .permittedNumberOfCallsInHalfOpenState(cfg.getPermittedCallsInHalfOpenState())
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .recordExceptions(
                        OperatorCommunicationException.class,
                        TimeoutException.class,
                        BulkheadFullException.class,
                        RuntimeException.class)
                .build();

        CircuitBreaker cb = circuitBreakerRegistry.find(name)
                .orElseGet(() -> registerNewCircuitBreaker(operatorCode, name, cbConfig));

        bulkheadRegistry.find(name).orElseGet(() -> bulkheadRegistry.bulkhead(name, BulkheadConfig.custom()
                .maxConcurrentCalls(cfg.getBulkheadMaxConcurrentCalls())
                .maxWaitDuration(Duration.ofMillis(cfg.getBulkheadMaxWaitMs()))
                .build()));

        timeLimiterRegistry.find(name).orElseGet(() -> timeLimiterRegistry.timeLimiter(name, TimeLimiterConfig.custom()
                .timeoutDuration(Duration.ofMillis(cfg.getTimeoutMs()))
                .cancelRunningFuture(true)
                .build()));

        retryRegistry.find(name).orElseGet(() -> retryRegistry.retry(name, RetryConfig.custom()
                .maxAttempts(cfg.getReadRetryMaxAttempts())
                .waitDuration(Duration.ofMillis(cfg.getReadRetryWaitMs()))
                .retryOnException(ex -> !(ex instanceof CallNotPermittedException)
                        && !(ex.getCause() instanceof CallNotPermittedException))
                .build()));

        if (meterRegistry.find("voltgrid_operator_circuit_state").tag("operator", operatorCode).gauge() == null) {
            Gauge.builder("voltgrid_operator_circuit_state", cb, breaker -> switch (breaker.getState()) {
                case OPEN, FORCED_OPEN -> 1.0;
                case HALF_OPEN -> 2.0;
                default -> 0.0;
            })
                    .description("0=CLOSED, 1=OPEN/FORCED_OPEN, 2=HALF_OPEN")
                    .tag("operator", operatorCode)
                    .tag("circuit", name)
                    .register(meterRegistry);
        }
    }

    private CircuitBreaker registerNewCircuitBreaker(
            String operatorCode,
            String name,
            CircuitBreakerConfig cbConfig) {
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(name, cbConfig);
        cb.getEventPublisher().onStateTransition(event -> {
            CircuitBreaker.State toState = event.getStateTransition().getToState();
            log.warn("CircuitBreaker {} transitioned {} -> {}",
                    name, event.getStateTransition().getFromState(), toState);
            if (toState == CircuitBreaker.State.OPEN || toState == CircuitBreaker.State.FORCED_OPEN) {
                int marked = simulatorEngine.markOperatorChargersUnknownAndPublish(
                        operatorCode, "cb-open-" + operatorCode);
                log.info("Marked {} chargers as UNKNOWN for open circuit operator={}", marked, operatorCode);
            }
        });
        return cb;
    }

    private void recordCommandOutcome(String operatorCode, String command, String outcome) {
        Counter.builder("voltgrid_operator_commands_total")
                .tag("operator", operatorCode)
                .tag("command", command)
                .tag("outcome", outcome)
                .register(meterRegistry)
                .increment();
    }

    private static String resourceName(String operatorCode) {
        return "operator-" + operatorCode;
    }

    private static String classifyFailure(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor.getCause() != null && cursor instanceof RuntimeException
                && !(cursor instanceof CallNotPermittedException)
                && !(cursor instanceof BulkheadFullException)
                && !(cursor instanceof OperatorCommunicationException)) {
            cursor = cursor.getCause();
        }
        return cursor.getClass().getSimpleName() + ": " + cursor.getMessage();
    }
}
