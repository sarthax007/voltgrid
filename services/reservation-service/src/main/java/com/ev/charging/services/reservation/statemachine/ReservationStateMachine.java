package com.ev.charging.services.reservation.statemachine;

import com.ev.charging.services.model.Reservation.ReservationStatus;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Enforces legal reservation lifecycle transitions across all 7 states:
 * {@code PENDING_PAYMENT -> CONFIRMED -> IN_PROGRESS -> COMPLETED / CANCELLED / EXPIRED / NO_SHOW}.
 */
public final class ReservationStateMachine {

    private static final Map<ReservationStatus, Set<ReservationStatus>> ALLOWED_TRANSITIONS;

    static {
        Map<ReservationStatus, Set<ReservationStatus>> map = new EnumMap<>(ReservationStatus.class);
        map.put(ReservationStatus.PENDING_PAYMENT, EnumSet.of(
                ReservationStatus.CONFIRMED,
                ReservationStatus.CANCELLED,
                ReservationStatus.EXPIRED));
        map.put(ReservationStatus.CONFIRMED, EnumSet.of(
                ReservationStatus.IN_PROGRESS,
                ReservationStatus.CANCELLED,
                ReservationStatus.NO_SHOW));
        map.put(ReservationStatus.IN_PROGRESS, EnumSet.of(
                ReservationStatus.COMPLETED));
        map.put(ReservationStatus.COMPLETED, EnumSet.noneOf(ReservationStatus.class));
        map.put(ReservationStatus.CANCELLED, EnumSet.noneOf(ReservationStatus.class));
        map.put(ReservationStatus.EXPIRED, EnumSet.noneOf(ReservationStatus.class));
        map.put(ReservationStatus.NO_SHOW, EnumSet.noneOf(ReservationStatus.class));
        ALLOWED_TRANSITIONS = Collections.unmodifiableMap(map);
    }

    private ReservationStateMachine() {
    }

    public static boolean isAllowed(ReservationStatus from, ReservationStatus to) {
        if (from == null || to == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static Set<ReservationStatus> allowedTargets(ReservationStatus from) {
        if (from == null) {
            return Set.of();
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
    }

    public static void assertTransitionAllowed(ReservationStatus from, ReservationStatus to) {
        if (!isAllowed(from, to)) {
            throw new IllegalReservationTransitionException(from, to);
        }
    }

    public static String outboxTopicFor(ReservationStatus status) {
        return switch (status) {
            case PENDING_PAYMENT -> "reservation.created";
            case CONFIRMED -> "reservation.confirmed";
            case IN_PROGRESS -> "reservation.started";
            case COMPLETED -> "reservation.completed";
            case CANCELLED -> "reservation.cancelled";
            case EXPIRED -> "reservation.expired";
            case NO_SHOW -> "reservation.no_show";
        };
    }

    public static boolean holdsSlot(ReservationStatus status) {
        return status == ReservationStatus.PENDING_PAYMENT
                || status == ReservationStatus.CONFIRMED
                || status == ReservationStatus.IN_PROGRESS;
    }

    /**
     * Exception raised when an illegal state transition is attempted (mapped to HTTP 409 Conflict).
     */
    public static class IllegalReservationTransitionException extends ResponseStatusException {
        public IllegalReservationTransitionException(ReservationStatus from, ReservationStatus to) {
            super(HttpStatus.CONFLICT, "Illegal reservation state transition: " + from + " -> " + to);
        }
    }
}
