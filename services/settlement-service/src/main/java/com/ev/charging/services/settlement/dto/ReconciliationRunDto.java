package com.ev.charging.services.settlement.dto;

import com.ev.charging.services.settlement.model.ReconciliationDiscrepancy;
import com.ev.charging.services.settlement.model.ReconciliationRun;

import java.time.Instant;
import java.util.List;

public record ReconciliationRunDto(
        Long runId,
        Instant ranAt,
        int paymentsChecked,
        int reservationsChecked,
        int invoicesChecked,
        int discrepancyCount,
        int repairedCount,
        boolean alertTriggered,
        String status,
        List<DiscrepancyItemDto> discrepancies) {

    public static ReconciliationRunDto from(
            ReconciliationRun run,
            List<ReconciliationDiscrepancy> discrepancies) {
        return new ReconciliationRunDto(
                run.getId(),
                run.getRanAt(),
                run.getPaymentsChecked(),
                run.getReservationsChecked(),
                run.getInvoicesChecked(),
                run.getDiscrepancyCount(),
                run.getRepairedCount(),
                run.isAlertTriggered(),
                run.getStatus(),
                discrepancies.stream().map(DiscrepancyItemDto::from).toList());
    }

    public record DiscrepancyItemDto(
            Long id,
            String discrepancyType,
            String entityRef,
            String expectedValue,
            String actualValue,
            boolean autoRepaired,
            String resolutionNotes) {

        public static DiscrepancyItemDto from(ReconciliationDiscrepancy d) {
            return new DiscrepancyItemDto(
                    d.getId(),
                    d.getDiscrepancyType(),
                    d.getEntityRef(),
                    d.getExpectedValue(),
                    d.getActualValue(),
                    d.isAutoRepaired(),
                    d.getResolutionNotes());
        }
    }
}
