package com.ev.charging.services.reservation.lock;

/**
 * Handle representing an acquired charger-slot lock (either Redis NX lock or DB row lock fallback).
 */
public record SlotLockHandle(
        String lockKey,
        String ownerToken,
        LockBackend backend) {

    public enum LockBackend {
        REDIS,
        DATABASE_ROW_LOCK
    }
}
