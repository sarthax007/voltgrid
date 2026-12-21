package com.ev.charging.services.operatoradapter.adapter;

import com.ev.charging.services.operatoradapter.model.NormalizedChargerStatus;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Maps heterogeneous OCPP 1.6/2.0.1 and partner REST charger statuses into canonical
 * {@link NormalizedChargerStatus} values and slot counts.
 */
@Component
public class OperatorStatusNormalizer {

    public NormalizedChargerStatus normalize(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return NormalizedChargerStatus.UNKNOWN;
        }
        return switch (rawStatus.trim().toUpperCase(Locale.ROOT)) {
            case "AVAILABLE", "READY", "FREE", "IDLE" -> NormalizedChargerStatus.AVAILABLE;
            case "PREPARING", "FINISHING", "OCCUPIED", "BUSY", "SUSPENDEDEVSE", "SUSPENDEDEV" ->
                    NormalizedChargerStatus.OCCUPIED;
            case "RESERVED", "BOOKED" -> NormalizedChargerStatus.RESERVED;
            case "CHARGING", "IN_USE", "ACTIVE" -> NormalizedChargerStatus.CHARGING;
            case "FAULTED", "ERROR", "TRIPPED" -> NormalizedChargerStatus.FAULTED;
            case "UNAVAILABLE", "OFFLINE", "DOWN", "DISCONNECTED" -> NormalizedChargerStatus.OFFLINE;
            default -> NormalizedChargerStatus.UNKNOWN;
        };
    }

    public int freeSlotsFor(NormalizedChargerStatus status) {
        return status == null ? 0 : status.defaultFreeSlots();
    }
}
