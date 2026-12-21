package com.ev.charging.services.operatoradapter.dto;

import com.ev.charging.services.operatoradapter.model.OperatorBehaviorMode;
import com.ev.charging.services.operatoradapter.model.OperatorProtocol;

public record OperatorHealthSummaryDto(
        String operatorCode,
        OperatorProtocol protocol,
        OperatorBehaviorMode behaviorMode,
        String circuitBreakerState,
        float failureRatePct,
        int bufferedCalls,
        int availableBulkheadCalls,
        int chargerCount) {
}
