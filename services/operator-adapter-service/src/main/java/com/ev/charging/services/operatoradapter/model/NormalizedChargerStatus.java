package com.ev.charging.services.operatoradapter.model;

/**
 * Canonical VoltGrid charger availability states aligned with availability-service.
 */
public enum NormalizedChargerStatus {
    AVAILABLE(1),
    OCCUPIED(0),
    RESERVED(0),
    CHARGING(0),
    FAULTED(0),
    OFFLINE(0),
    UNKNOWN(0);

    private final int defaultFreeSlots;

    NormalizedChargerStatus(int defaultFreeSlots) {
        this.defaultFreeSlots = defaultFreeSlots;
    }

    public int defaultFreeSlots() {
        return defaultFreeSlots;
    }
}
