package com.ev.charging.services.operatoradapter.controller;

import com.ev.charging.services.operatoradapter.dto.ConfigureOperatorBehaviorRequest;
import com.ev.charging.services.operatoradapter.dto.InjectFaultRequest;
import com.ev.charging.services.operatoradapter.dto.SimulatorChargersResponse;
import com.ev.charging.services.operatoradapter.dto.SimulatorStatusChangeRequest;
import com.ev.charging.services.operatoradapter.dto.TriggerTelemetryBurstRequest;
import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.NormalizedChargerStatus;
import com.ev.charging.services.operatoradapter.service.ResilientOperatorGateway;
import com.ev.charging.services.operatoradapter.simulator.ChargerSimulatorEngine;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/simulator")
@RequiredArgsConstructor
public class SimulatorControlController {

    private final ChargerSimulatorEngine simulatorEngine;
    private final ResilientOperatorGateway gateway;

    @GetMapping("/chargers")
    public SimulatorChargersResponse listChargers(
            @RequestParam(required = false) String operatorCode,
            @RequestParam(required = false) NormalizedChargerStatus status,
            @RequestParam(defaultValue = "0") int limit) {
        List<ChargerStatusSnapshot> chargers = simulatorEngine.listChargers(operatorCode, status, limit);
        return new SimulatorChargersResponse(simulatorEngine.countChargers(), chargers.size(), chargers);
    }

    @PostMapping("/operators/{operatorCode}/behavior")
    public Map<String, Object> configureBehavior(
            @PathVariable String operatorCode,
            @Valid @RequestBody ConfigureOperatorBehaviorRequest request) {
        ChargerSimulatorEngine.OperatorBehaviorConfig cfg = simulatorEngine.configureBehavior(operatorCode, request);
        return Map.of(
                "operatorCode", operatorCode,
                "mode", cfg.getMode(),
                "artificialDelayMs", cfg.getArtificialDelayMs(),
                "startShouldFail", cfg.isStartShouldFail(),
                "stopShouldFail", cfg.isStopShouldFail(),
                "statusShouldFail", cfg.isStatusShouldFail());
    }

    @PostMapping("/chargers/{chargerId}/status")
    public ChargerStatusSnapshot setChargerStatus(
            @PathVariable String chargerId,
            @Valid @RequestBody SimulatorStatusChangeRequest request) {
        return simulatorEngine.setChargerStatusAndPublish(
                chargerId,
                request.rawStatus(),
                request.powerKw(),
                request.freeSlots(),
                request.traceId());
    }

    @PostMapping("/chargers/{chargerId}/fault")
    public ChargerStatusSnapshot injectFault(
            @PathVariable String chargerId,
            @Valid @RequestBody InjectFaultRequest request) {
        return simulatorEngine.injectFaultAndPublish(chargerId, request.faultCode(), request.traceId());
    }

    @PostMapping("/sessions/{sessionId}/telemetry")
    public List<MeterReadingSnapshot> emitTelemetryBurst(
            @PathVariable Long sessionId,
            @Valid @RequestBody TriggerTelemetryBurstRequest request) {
        return simulatorEngine.emitTelemetryBurst(
                sessionId,
                request.chargerId(),
                request.steps(),
                request.stepSeconds(),
                request.traceId());
    }

    @PostMapping("/reset")
    public Map<String, Object> reset() {
        simulatorEngine.reset();
        gateway.resetResilienceStates();
        return Map.of("status", "RESET", "chargers", simulatorEngine.countChargers());
    }
}
