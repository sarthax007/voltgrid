package com.ev.charging.services.operatoradapter.dto;

import com.ev.charging.services.operatoradapter.model.ChargerStatusSnapshot;

import java.util.List;

public record SimulatorChargersResponse(
        int totalChargers,
        int returnedCount,
        List<ChargerStatusSnapshot> chargers) {
}
