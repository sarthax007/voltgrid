package com.ev.charging.services.availability.model;

/**
 * Live availability states stored per charger in Redis.
 */
public enum ChargerAvailabilityStatus {
    AVAILABLE,
    OCCUPIED,
    RESERVED,
    CHARGING,
    FAULTED,
    OFFLINE,
    UNKNOWN
}
