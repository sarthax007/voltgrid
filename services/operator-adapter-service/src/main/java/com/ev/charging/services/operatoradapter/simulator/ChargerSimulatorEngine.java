package com.ev.charging.services.operatoradapter.simulator;

import com.ev.charging.services.operatoradapter.adapter.OperatorStatusNormalizer;
import com.ev.charging.services.operatoradapter.config.OperatorAdapterProperties;
import com.ev.charging.services.operatoradapter.dto.ConfigureOperatorBehaviorRequest;
import com.ev.charging.services.operatoradapter.exception.OperatorCommunicationException;
import com.ev.charging.services.operatoradapter.kafka.OperatorEventPublisher;
import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.NormalizedChargerStatus;
import com.ev.charging.services.operatoradapter.model.OperatorBehaviorMode;
import com.ev.charging.services.operatoradapter.model.OperatorProtocol;
import com.ev.charging.services.operatoradapter.model.StartSessionCommand;
import com.ev.charging.services.operatoradapter.model.StartSessionResult;
import com.ev.charging.services.operatoradapter.model.StopSessionCommand;
import com.ev.charging.services.operatoradapter.model.StopSessionResult;
import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simulates >= 100 chargers across multiple EV charging operators with configurable
 * failure/latency modes, start/stop command outcomes, realistic charging curves, and Kafka events.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChargerSimulatorEngine {

    public static final String OPERATOR_OCPP_A = "OCPP_SIM_A";
    public static final String OPERATOR_REST_B = "REST_CPO_B";
    public static final String OPERATOR_FLAKY_C = "FLAKY_CPO_C";

    private static final double[] POWER_TIERS_KW = {22.0, 60.0, 120.0, 150.0};
    private static final String[] OCPP_INITIAL_STATES = {"Available", "Available", "Preparing", "Charging"};
    private static final String[] REST_INITIAL_STATES = {"READY", "READY", "BUSY", "IN_USE"};

    private final OperatorAdapterProperties properties;
    private final OperatorStatusNormalizer normalizer;
    private final OperatorEventPublisher eventPublisher;

    private final Map<String, SimulatedCharger> chargers = new ConcurrentHashMap<>();
    private final Map<String, OperatorBehaviorConfig> behaviors = new ConcurrentHashMap<>();
    private final Map<Long, ActiveSessionState> activeSessions = new ConcurrentHashMap<>();
    private final AtomicInteger rotationCursor = new AtomicInteger(0);

    @PostConstruct
    public void initializePool() {
        reset();
    }

    public synchronized void reset() {
        chargers.clear();
        activeSessions.clear();
        behaviors.clear();
        rotationCursor.set(0);

        behaviors.put(OPERATOR_OCPP_A, new OperatorBehaviorConfig(
                OperatorBehaviorMode.NORMAL, 0L, false, false, false, "OCPP simulator error"));
        behaviors.put(OPERATOR_REST_B, new OperatorBehaviorConfig(
                OperatorBehaviorMode.NORMAL, 0L, false, false, false, "REST partner unavailable"));
        behaviors.put(OPERATOR_FLAKY_C, new OperatorBehaviorConfig(
                OperatorBehaviorMode.NORMAL, 0L, false, false, false, "Flaky partner timeout/error"));

        int total = Math.max(100, properties.getSimulator().getInitialChargers());
        for (int i = 1; i <= total; i++) {
            String chargerId = String.format("CHG-%03d", i);
            long stationId = ((i - 1) / 5L) + 1L;
            String opCode;
            OperatorProtocol protocol;
            String rawStatus;

            int bucket = (i - 1) % 3;
            if (bucket == 0) {
                opCode = OPERATOR_OCPP_A;
                protocol = OperatorProtocol.OCPP_JSON;
                rawStatus = OCPP_INITIAL_STATES[i % OCPP_INITIAL_STATES.length];
            } else if (bucket == 1) {
                opCode = OPERATOR_REST_B;
                protocol = OperatorProtocol.REST_PARTNER;
                rawStatus = REST_INITIAL_STATES[i % REST_INITIAL_STATES.length];
            } else {
                opCode = OPERATOR_FLAKY_C;
                protocol = OperatorProtocol.FLAKY_MOCK;
                rawStatus = OCPP_INITIAL_STATES[i % OCPP_INITIAL_STATES.length];
            }

            double maxPowerKw = POWER_TIERS_KW[i % POWER_TIERS_KW.length];
            double nominalVoltage = maxPowerKw >= 120.0 ? 800.0 : 400.0;
            NormalizedChargerStatus normalized = normalizer.normalize(rawStatus);
            double currentKw = normalized == NormalizedChargerStatus.CHARGING ? round2(maxPowerKw * 0.75) : 0.0;

            chargers.put(chargerId, new SimulatedCharger(
                    chargerId,
                    stationId,
                    opCode,
                    protocol,
                    rawStatus,
                    normalized,
                    normalizer.freeSlotsFor(normalized),
                    maxPowerKw,
                    currentKw,
                    nominalVoltage,
                    Instant.now()));
        }
        log.info("Initialized charger simulator with {} chargers across {} operators", total, behaviors.size());
    }

    public int countChargers() {
        return chargers.size();
    }

    public List<ChargerStatusSnapshot> listChargers(
            String operatorCode, NormalizedChargerStatus statusFilter, int limit) {
        int effectiveLimit = limit > 0 ? limit : chargers.size();
        return chargers.values().stream()
                .filter(ch -> operatorCode == null || operatorCode.isBlank()
                        || ch.getOperatorCode().equalsIgnoreCase(operatorCode))
                .filter(ch -> statusFilter == null || ch.getStatus() == statusFilter)
                .sorted(Comparator.comparing(SimulatedCharger::getChargerId))
                .limit(effectiveLimit)
                .map(SimulatedCharger::toSnapshot)
                .toList();
    }

    public String resolveOperatorCode(String chargerId, String requestedOperatorCode) {
        if (requestedOperatorCode != null && !requestedOperatorCode.isBlank()) {
            return requestedOperatorCode.trim();
        }
        SimulatedCharger ch = chargers.get(chargerId);
        return ch != null ? ch.getOperatorCode() : OPERATOR_OCPP_A;
    }

    public OperatorBehaviorConfig getBehavior(String operatorCode) {
        return behaviors.computeIfAbsent(operatorCode, code -> new OperatorBehaviorConfig(
                OperatorBehaviorMode.NORMAL, 0L, false, false, false, "Simulated operator error"));
    }

    public OperatorBehaviorConfig configureBehavior(String operatorCode, ConfigureOperatorBehaviorRequest req) {
        String msg = (req.failureMessage() == null || req.failureMessage().isBlank())
                ? "Configured operator failure for " + operatorCode
                : req.failureMessage();
        OperatorBehaviorConfig cfg = new OperatorBehaviorConfig(
                req.mode(),
                req.artificialDelayMs(),
                req.startShouldFail(),
                req.stopShouldFail(),
                req.statusShouldFail(),
                msg);
        behaviors.put(operatorCode, cfg);
        return cfg;
    }

    public StartSessionResult executeStartSession(
            String expectedOperatorCode,
            OperatorProtocol protocol,
            StartSessionCommand command) {
        simulateTransportBehavior(expectedOperatorCode, true);

        OperatorBehaviorConfig cfg = getBehavior(expectedOperatorCode);
        if (cfg.isStartShouldFail()) {
            String message = "RemoteStartTransaction rejected by "
                    + expectedOperatorCode + ": " + cfg.getFailureMessage();
            eventPublisher.publishCommandFailed(
                    expectedOperatorCode, command.chargerId(), command.sessionId(), "START_SESSION",
                    message, command.traceId());
            return new StartSessionResult(
                    false, false, expectedOperatorCode, protocol, command.chargerId(), command.sessionId(),
                    null, NormalizedChargerStatus.FAULTED, message, command.traceId(), Instant.now());
        }

        SimulatedCharger charger = requireOrRegisterCharger(command.chargerId(), expectedOperatorCode, protocol);
        synchronized (charger) {
            charger.setRawStatus(protocol == OperatorProtocol.REST_PARTNER ? "IN_USE" : "Charging");
            charger.setStatus(NormalizedChargerStatus.CHARGING);
            charger.setFreeSlots(0);
            charger.setCurrentPowerKw(round2(charger.getMaxPowerKw() * 0.45));
            charger.setUpdatedAt(Instant.now());
        }

        String opRef = expectedOperatorCode + "-TX-" + command.sessionId();
        ActiveSessionState session = new ActiveSessionState(
                command.sessionId(),
                charger.getChargerId(),
                expectedOperatorCode,
                opRef,
                charger.getMaxPowerKw(),
                charger.getNominalVoltage(),
                round2(charger.getMaxPowerKw() * 0.45),
                0.0,
                18,
                Instant.now());
        activeSessions.put(command.sessionId(), session);

        eventPublisher.publishChargerStatus(charger.toSnapshot(), command.traceId());
        return new StartSessionResult(
                true, false, expectedOperatorCode, protocol, charger.getChargerId(), command.sessionId(),
                opRef, NormalizedChargerStatus.CHARGING, "RemoteStartTransaction accepted",
                command.traceId(), Instant.now());
    }

    public StopSessionResult executeStopSession(
            String expectedOperatorCode,
            OperatorProtocol protocol,
            StopSessionCommand command) {
        simulateTransportBehavior(expectedOperatorCode, true);

        OperatorBehaviorConfig cfg = getBehavior(expectedOperatorCode);
        if (cfg.isStopShouldFail()) {
            String message = "RemoteStopTransaction rejected by "
                    + expectedOperatorCode + ": " + cfg.getFailureMessage();
            eventPublisher.publishCommandFailed(
                    expectedOperatorCode, command.chargerId(), command.sessionId(), "STOP_SESSION",
                    message, command.traceId());
            return new StopSessionResult(
                    false, false, expectedOperatorCode, protocol, command.chargerId(), command.sessionId(),
                    command.operatorSessionRef(), 0.0, NormalizedChargerStatus.CHARGING,
                    message, command.traceId(), Instant.now());
        }

        ActiveSessionState removed = activeSessions.remove(command.sessionId());
        double finalEnergy = removed != null ? removed.getEnergyKwh() : 0.0;
        String opRef = removed != null ? removed.getOperatorSessionRef() : command.operatorSessionRef();

        SimulatedCharger charger = requireOrRegisterCharger(command.chargerId(), expectedOperatorCode, protocol);
        synchronized (charger) {
            charger.setRawStatus(protocol == OperatorProtocol.REST_PARTNER ? "READY" : "Available");
            charger.setStatus(NormalizedChargerStatus.AVAILABLE);
            charger.setFreeSlots(1);
            charger.setCurrentPowerKw(0.0);
            charger.setUpdatedAt(Instant.now());
        }

        eventPublisher.publishChargerStatus(charger.toSnapshot(), command.traceId());
        return new StopSessionResult(
                true, false, expectedOperatorCode, protocol, charger.getChargerId(), command.sessionId(),
                opRef, round3(finalEnergy), NormalizedChargerStatus.AVAILABLE,
                "RemoteStopTransaction accepted", command.traceId(), Instant.now());
    }

    public ChargerStatusSnapshot queryChargerStatus(
            String expectedOperatorCode,
            OperatorProtocol protocol,
            String chargerId) {
        simulateTransportBehavior(expectedOperatorCode, true);

        OperatorBehaviorConfig cfg = getBehavior(expectedOperatorCode);
        if (cfg.isStatusShouldFail()) {
            throw new OperatorCommunicationException(
                    expectedOperatorCode, "Status poll failure: " + cfg.getFailureMessage());
        }

        SimulatedCharger charger = requireOrRegisterCharger(chargerId, expectedOperatorCode, protocol);
        return charger.toSnapshot();
    }

    public MeterReadingSnapshot sampleMeterReading(
            String expectedOperatorCode,
            Long sessionId,
            String chargerId,
            int elapsedSeconds,
            boolean publishEvent,
            String traceId) {
        simulateTransportBehavior(expectedOperatorCode, false);
        SimulatedCharger charger = requireOrRegisterCharger(
                chargerId, expectedOperatorCode, OperatorProtocol.OCPP_JSON);

        ActiveSessionState state = activeSessions.computeIfAbsent(sessionId, id -> new ActiveSessionState(
                id,
                charger.getChargerId(),
                expectedOperatorCode,
                expectedOperatorCode + "-TX-" + id,
                charger.getMaxPowerKw(),
                charger.getNominalVoltage(),
                round2(charger.getMaxPowerKw() * 0.45),
                0.0,
                18,
                Instant.now()));

        MeterReadingSnapshot reading;
        synchronized (state) {
            int soc = state.getSocPercent();
            double maxKw = state.getMaxPowerKw();
            double powerKw;
            if (soc < 20) {
                powerKw = maxKw * (0.45 + 0.55 * (soc / 20.0));
            } else if (soc < 80) {
                powerKw = maxKw * 0.96;
            } else {
                double taperFraction = Math.max(0.20, 0.96 - ((soc - 80) / 20.0) * 0.76);
                powerKw = maxKw * taperFraction;
            }

            double deltaKwh = powerKw * (Math.max(1, elapsedSeconds) / 3600.0);
            double nextEnergy = state.getEnergyKwh() + deltaKwh;
            double voltageV = state.getNominalVoltage() * (0.94 + 0.08 * (soc / 100.0));
            double currentA = (powerKw * 1000.0) / voltageV;
            int socDelta = Math.max(1, (int) Math.round(deltaKwh * 1.4));
            int nextSoc = Math.min(100, soc + socDelta);

            state.setCurrentPowerKw(round2(powerKw));
            state.setEnergyKwh(round3(nextEnergy));
            state.setSocPercent(nextSoc);
            state.setLastUpdatedAt(Instant.now());

            synchronized (charger) {
                charger.setCurrentPowerKw(state.getCurrentPowerKw());
                charger.setUpdatedAt(state.getLastUpdatedAt());
            }

            reading = new MeterReadingSnapshot(
                    sessionId,
                    charger.getChargerId(),
                    expectedOperatorCode,
                    round2(powerKw),
                    round3(nextEnergy),
                    round2(voltageV),
                    round2(currentA),
                    nextSoc,
                    state.getLastUpdatedAt());
        }

        if (publishEvent) {
            eventPublisher.publishMeterReading(reading, traceId);
        }
        return reading;
    }

    public ChargerStatusSnapshot setChargerStatusAndPublish(
            String chargerId,
            String rawStatus,
            Double powerKw,
            Integer freeSlots,
            String traceId) {
        SimulatedCharger charger = requireOrRegisterCharger(chargerId, OPERATOR_OCPP_A, OperatorProtocol.OCPP_JSON);
        NormalizedChargerStatus normalized = normalizer.normalize(rawStatus);
        int resolvedSlots = freeSlots != null ? freeSlots : normalizer.freeSlotsFor(normalized);
        double resolvedPower = powerKw != null
                ? round2(powerKw)
                : (normalized == NormalizedChargerStatus.CHARGING ? round2(charger.getMaxPowerKw() * 0.85) : 0.0);

        synchronized (charger) {
            charger.setRawStatus(rawStatus);
            charger.setStatus(normalized);
            charger.setFreeSlots(resolvedSlots);
            charger.setCurrentPowerKw(resolvedPower);
            charger.setUpdatedAt(Instant.now());
        }

        ChargerStatusSnapshot snapshot = charger.toSnapshot();
        eventPublisher.publishChargerStatus(snapshot, traceId);
        return snapshot;
    }

    public ChargerStatusSnapshot injectFaultAndPublish(String chargerId, String faultCode, String traceId) {
        ChargerStatusSnapshot snapshot = setChargerStatusAndPublish(chargerId, "Faulted", 0.0, 0, traceId);
        activeSessions.values().removeIf(s -> s.getChargerId().equals(chargerId));
        eventPublisher.publishCommandFailed(
                snapshot.operatorCode(), chargerId, null, "FAULT_INJECTION", faultCode, traceId);
        return snapshot;
    }

    public int markOperatorChargersUnknownAndPublish(String operatorCode, String traceId) {
        int updated = 0;
        for (SimulatedCharger charger : chargers.values()) {
            if (charger.getOperatorCode().equalsIgnoreCase(operatorCode)) {
                ChargerStatusSnapshot unknownSnapshot;
                synchronized (charger) {
                    charger.setRawStatus("CIRCUIT_OPEN");
                    charger.setStatus(NormalizedChargerStatus.UNKNOWN);
                    charger.setFreeSlots(0);
                    charger.setCurrentPowerKw(0.0);
                    charger.setUpdatedAt(Instant.now());
                    unknownSnapshot = charger.toSnapshot();
                }
                eventPublisher.publishChargerStatus(unknownSnapshot, traceId);
                updated++;
            }
        }
        return updated;
    }

    public List<ChargerStatusSnapshot> fallbackSnapshotsForOperator(String operatorCode) {
        return chargers.values().stream()
                .filter(ch -> ch.getOperatorCode().equalsIgnoreCase(operatorCode))
                .sorted(Comparator.comparing(SimulatedCharger::getChargerId))
                .map(SimulatedCharger::toSnapshot)
                .toList();
    }

    public List<MeterReadingSnapshot> emitTelemetryBurst(
            Long sessionId,
            String chargerId,
            int steps,
            int stepSeconds,
            String traceId) {
        String opCode = resolveOperatorCode(chargerId, null);
        List<MeterReadingSnapshot> readings = new ArrayList<>(steps);
        for (int i = 0; i < steps; i++) {
            readings.add(sampleMeterReading(opCode, sessionId, chargerId, stepSeconds, true, traceId));
        }
        return readings;
    }

    public void simulateTick() {
        List<String> keys = chargers.keySet().stream().sorted().toList();
        if (keys.isEmpty()) {
            return;
        }
        int cursor = rotationCursor.getAndUpdate(i -> (i + 5) % keys.size());
        for (int offset = 0; offset < 5; offset++) {
            String id = keys.get((cursor + offset) % keys.size());
            SimulatedCharger ch = chargers.get(id);
            if (ch == null) {
                continue;
            }
            OperatorBehaviorConfig cfg = getBehavior(ch.getOperatorCode());
            if (cfg.getMode() != OperatorBehaviorMode.NORMAL) {
                continue;
            }
            String nextRaw = ch.getStatus() == NormalizedChargerStatus.AVAILABLE ? "Charging" : "Available";
            setChargerStatusAndPublish(id, nextRaw, null, null, "sim-tick-" + id);
        }
        for (ActiveSessionState session : activeSessions.values()) {
            OperatorBehaviorConfig cfg = getBehavior(session.getOperatorCode());
            if (cfg.getMode() == OperatorBehaviorMode.NORMAL) {
                sampleMeterReading(
                        session.getOperatorCode(),
                        session.getSessionId(),
                        session.getChargerId(),
                        properties.getSimulator().getTelemetryStepSeconds(),
                        true,
                        "sim-meter-" + session.getSessionId());
            }
        }
    }

    private void simulateTransportBehavior(String operatorCode, boolean throwOnFailing) {
        OperatorBehaviorConfig cfg = getBehavior(operatorCode);
        if (cfg.getArtificialDelayMs() > 0) {
            try {
                Thread.sleep(cfg.getArtificialDelayMs());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new OperatorCommunicationException(operatorCode, "Interrupted during slow operator call", ex);
            }
        }
        if (throwOnFailing && cfg.getMode() == OperatorBehaviorMode.FAILING) {
            throw new OperatorCommunicationException(operatorCode, cfg.getFailureMessage());
        }
    }

    private SimulatedCharger requireOrRegisterCharger(
            String chargerId,
            String operatorCode,
            OperatorProtocol protocol) {
        return chargers.computeIfAbsent(chargerId, id -> new SimulatedCharger(
                id,
                1L,
                operatorCode,
                protocol,
                protocol == OperatorProtocol.REST_PARTNER ? "READY" : "Available",
                NormalizedChargerStatus.AVAILABLE,
                1,
                120.0,
                0.0,
                800.0,
                Instant.now()));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    @Getter
    @Setter
    public static class OperatorBehaviorConfig {
        private final OperatorBehaviorMode mode;
        private final long artificialDelayMs;
        private final boolean startShouldFail;
        private final boolean stopShouldFail;
        private final boolean statusShouldFail;
        private final String failureMessage;

        public OperatorBehaviorConfig(
                OperatorBehaviorMode mode,
                long artificialDelayMs,
                boolean startShouldFail,
                boolean stopShouldFail,
                boolean statusShouldFail,
                String failureMessage) {
            this.mode = mode;
            this.artificialDelayMs = artificialDelayMs;
            this.startShouldFail = startShouldFail;
            this.stopShouldFail = stopShouldFail;
            this.statusShouldFail = statusShouldFail;
            this.failureMessage = failureMessage;
        }
    }

    @Getter
    @Setter
    private static class SimulatedCharger {
        private final String chargerId;
        private final Long stationId;
        private final String operatorCode;
        private final OperatorProtocol protocol;
        private String rawStatus;
        private NormalizedChargerStatus status;
        private int freeSlots;
        private final double maxPowerKw;
        private double currentPowerKw;
        private final double nominalVoltage;
        private Instant updatedAt;

        SimulatedCharger(
                String chargerId,
                Long stationId,
                String operatorCode,
                OperatorProtocol protocol,
                String rawStatus,
                NormalizedChargerStatus status,
                int freeSlots,
                double maxPowerKw,
                double currentPowerKw,
                double nominalVoltage,
                Instant updatedAt) {
            this.chargerId = chargerId;
            this.stationId = stationId;
            this.operatorCode = operatorCode;
            this.protocol = protocol;
            this.rawStatus = rawStatus;
            this.status = status;
            this.freeSlots = freeSlots;
            this.maxPowerKw = maxPowerKw;
            this.currentPowerKw = currentPowerKw;
            this.nominalVoltage = nominalVoltage;
            this.updatedAt = updatedAt;
        }

        ChargerStatusSnapshot toSnapshot() {
            return new ChargerStatusSnapshot(
                    chargerId, stationId, operatorCode, protocol, status, freeSlots,
                    rawStatus, currentPowerKw, nominalVoltage, updatedAt);
        }
    }

    @Getter
    @Setter
    private static class ActiveSessionState {
        private final Long sessionId;
        private final String chargerId;
        private final String operatorCode;
        private final String operatorSessionRef;
        private final double maxPowerKw;
        private final double nominalVoltage;
        private double currentPowerKw;
        private double energyKwh;
        private int socPercent;
        private Instant lastUpdatedAt;

        ActiveSessionState(
                Long sessionId,
                String chargerId,
                String operatorCode,
                String operatorSessionRef,
                double maxPowerKw,
                double nominalVoltage,
                double currentPowerKw,
                double energyKwh,
                int socPercent,
                Instant lastUpdatedAt) {
            this.sessionId = sessionId;
            this.chargerId = chargerId;
            this.operatorCode = operatorCode;
            this.operatorSessionRef = operatorSessionRef;
            this.maxPowerKw = maxPowerKw;
            this.nominalVoltage = nominalVoltage;
            this.currentPowerKw = currentPowerKw;
            this.energyKwh = energyKwh;
            this.socPercent = socPercent;
            this.lastUpdatedAt = lastUpdatedAt;
        }
    }
}
