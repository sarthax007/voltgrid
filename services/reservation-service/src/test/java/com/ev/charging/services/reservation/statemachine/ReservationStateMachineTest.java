package com.ev.charging.services.reservation.statemachine;

import com.ev.charging.services.model.Reservation.ReservationStatus;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReservationStateMachineTest {

    private static final Map<ReservationStatus, Set<ReservationStatus>> EXPECTED = Map.of(
            ReservationStatus.PENDING_PAYMENT, Set.of(
                    ReservationStatus.CONFIRMED,
                    ReservationStatus.CANCELLED,
                    ReservationStatus.EXPIRED),
            ReservationStatus.CONFIRMED, Set.of(
                    ReservationStatus.IN_PROGRESS,
                    ReservationStatus.CANCELLED,
                    ReservationStatus.NO_SHOW),
            ReservationStatus.IN_PROGRESS, Set.of(ReservationStatus.COMPLETED),
            ReservationStatus.COMPLETED, Set.of(),
            ReservationStatus.CANCELLED, Set.of(),
            ReservationStatus.EXPIRED, Set.of(),
            ReservationStatus.NO_SHOW, Set.of());

    @Test
    void enforcesAllAllowedAndIllegalTransitionsAcrossFullMatrix() {
        for (ReservationStatus from : ReservationStatus.values()) {
            Set<ReservationStatus> allowed = EXPECTED.get(from);
            assertThat(ReservationStateMachine.allowedTargets(from)).containsExactlyInAnyOrderElementsOf(allowed);

            for (ReservationStatus to : ReservationStatus.values()) {
                if (allowed.contains(to)) {
                    assertThat(ReservationStateMachine.isAllowed(from, to)).isTrue();
                    assertThatCode(() -> ReservationStateMachine.assertTransitionAllowed(from, to))
                            .doesNotThrowAnyException();
                } else {
                    assertThat(ReservationStateMachine.isAllowed(from, to)).isFalse();
                    assertThatThrownBy(() -> ReservationStateMachine.assertTransitionAllowed(from, to))
                            .isInstanceOf(ReservationStateMachine.IllegalReservationTransitionException.class)
                            .hasMessageContaining("409");
                }
            }
        }
    }
}
