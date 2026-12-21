package com.ev.charging.services.operatoradapter.dto;

import com.ev.charging.services.operatoradapter.model.OperatorBehaviorMode;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record ConfigureOperatorBehaviorRequest(
        @NotNull OperatorBehaviorMode mode,
        @Min(0) long artificialDelayMs,
        boolean startShouldFail,
        boolean stopShouldFail,
        boolean statusShouldFail,
        String failureMessage) {
}
