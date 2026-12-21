package com.ev.charging.services.operatoradapter.controller;

import com.ev.charging.services.operatoradapter.dto.OperatorHealthSummaryDto;
import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;
import com.ev.charging.services.operatoradapter.model.MeterReadingSnapshot;
import com.ev.charging.services.operatoradapter.model.StartSessionCommand;
import com.ev.charging.services.operatoradapter.model.StartSessionResult;
import com.ev.charging.services.operatoradapter.model.StopSessionCommand;
import com.ev.charging.services.operatoradapter.model.StopSessionResult;
import com.ev.charging.services.operatoradapter.service.ResilientOperatorGateway;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/operators")
@RequiredArgsConstructor
public class OperatorAdapterController {

    private final ResilientOperatorGateway gateway;

    @PostMapping("/sessions/start")
    public ResponseEntity<StartSessionResult> startSession(@Valid @RequestBody StartSessionCommand command) {
        StartSessionResult result = gateway.startSession(command);
        HttpStatus status = result.fallback()
                ? HttpStatus.SERVICE_UNAVAILABLE
                : (result.accepted() ? HttpStatus.OK : HttpStatus.BAD_GATEWAY);
        return ResponseEntity.status(status).body(result);
    }

    @PostMapping("/sessions/stop")
    public ResponseEntity<StopSessionResult> stopSession(@Valid @RequestBody StopSessionCommand command) {
        StopSessionResult result = gateway.stopSession(command);
        HttpStatus status = result.fallback()
                ? HttpStatus.SERVICE_UNAVAILABLE
                : (result.accepted() ? HttpStatus.OK : HttpStatus.BAD_GATEWAY);
        return ResponseEntity.status(status).body(result);
    }

    @GetMapping("/chargers/{chargerId}/status")
    public ChargerStatusSnapshot getChargerStatus(
            @PathVariable String chargerId,
            @RequestParam(required = false) String operatorCode,
            @RequestParam(required = false) String traceId) {
        return gateway.getChargerStatus(chargerId, operatorCode, traceId);
    }

    @GetMapping("/sessions/{sessionId}/meter")
    public MeterReadingSnapshot getMeterReading(
            @PathVariable Long sessionId,
            @RequestParam String chargerId,
            @RequestParam(required = false) String operatorCode) {
        return gateway.fetchMeterReadings(sessionId, chargerId, operatorCode);
    }

    @GetMapping("/health")
    public List<OperatorHealthSummaryDto> operatorHealth() {
        return gateway.getOperatorHealthSummaries();
    }
}
