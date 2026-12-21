package com.ev.charging.services.settlement.controller;

import com.ev.charging.services.settlement.dto.PayoutDto;
import com.ev.charging.services.settlement.dto.ReconciliationRequest;
import com.ev.charging.services.settlement.dto.ReconciliationRunDto;
import com.ev.charging.services.settlement.dto.RunSettlementRequest;
import com.ev.charging.services.settlement.service.ReconciliationService;
import com.ev.charging.services.settlement.service.SettlementBatchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping({"/settlements", "/v1/settlements"})
@RequiredArgsConstructor
public class SettlementController {

    private final SettlementBatchService batchService;
    private final ReconciliationService reconciliationService;

    @PostMapping("/run")
    public List<PayoutDto> runSettlement(
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody RunSettlementRequest request) {
        return batchService.runSettlementForPeriod(request, traceId);
    }

    @GetMapping("/payouts")
    public List<PayoutDto> listPayouts(@RequestParam(required = false) Long operatorId) {
        return batchService.listPayouts(operatorId);
    }

    @PostMapping("/reconciliation/run")
    public ReconciliationRunDto runReconciliation(
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @RequestBody(required = false) ReconciliationRequest request) {
        return reconciliationService.runReconciliation(request, traceId);
    }

    @GetMapping("/reconciliation")
    public List<ReconciliationRunDto> getReconciliationReports() {
        return reconciliationService.getRecentRuns();
    }
}
