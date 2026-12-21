package com.ev.charging.services.reservation.scheduler;

import com.ev.charging.services.model.Reservation;
import com.ev.charging.services.model.Reservation.ReservationStatus;
import com.ev.charging.services.repository.ReservationRepository;
import com.ev.charging.services.reservation.config.ReservationProperties;
import com.ev.charging.services.reservation.dto.TransitionReservationRequest;
import com.ev.charging.services.reservation.service.ReservationCoreService;
import com.ev.charging.services.reservation.statemachine.ReservationStateMachine.IllegalReservationTransitionException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Distributed ShedLock-guarded jobs expiring unpaid {@code PENDING_PAYMENT} reservations
 * after the hold TTL and marking unstarted {@code CONFIRMED} bookings as {@code NO_SHOW}
 * after the grace window, releasing charger slots for new bookings.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "reservation.scheduler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class ReservationExpiryAndNoShowScheduler {

    private final ReservationRepository reservationRepository;
    private final ReservationCoreService coreService;
    private final ReservationProperties properties;
    private final Clock clock;

    private final AtomicInteger expiryJobRuns = new AtomicInteger();
    private final AtomicInteger noShowJobRuns = new AtomicInteger();

    @Scheduled(
            initialDelayString = "${reservation.scheduler.expiry-initial-delay-ms:30000}",
            fixedDelayString = "${reservation.scheduler.expiry-poll-ms:30000}")
    @SchedulerLock(
            name = "reservation_expire_pending",
            lockAtMostFor = "PT2M",
            lockAtLeastFor = "${reservation.scheduler.lock-at-least:PT5S}")
    public void runExpiryJob() {
        expiryJobRuns.incrementAndGet();
        expireDuePendingPayments();
    }

    @Scheduled(
            initialDelayString = "${reservation.scheduler.no-show-initial-delay-ms:30000}",
            fixedDelayString = "${reservation.scheduler.no-show-poll-ms:30000}")
    @SchedulerLock(
            name = "reservation_mark_no_show",
            lockAtMostFor = "PT2M",
            lockAtLeastFor = "${reservation.scheduler.lock-at-least:PT5S}")
    public void runNoShowJob() {
        noShowJobRuns.incrementAndGet();
        markDueNoShows();
    }

    public int expireDuePendingPayments() {
        Instant now = Instant.now(clock);
        Instant fallbackCutoff = now.minusSeconds(properties.getBooking().getHoldTtlSeconds());
        List<Reservation> due = reservationRepository.findExpiredPendingPayments(
                ReservationStatus.PENDING_PAYMENT, now, fallbackCutoff);
        int transitioned = 0;
        for (Reservation candidate : due) {
            try {
                coreService.transition(
                        candidate.getId(),
                        null,
                        new TransitionReservationRequest(
                                ReservationStatus.EXPIRED,
                                "3-minute payment hold expired",
                                "scheduler"),
                        null);
                transitioned++;
            } catch (IllegalReservationTransitionException | ObjectOptimisticLockingFailureException ex) {
                log.debug("Skipping already transitioned reservation id={}: {}", candidate.getId(), ex.getMessage());
            }
        }
        return transitioned;
    }

    public int markDueNoShows() {
        LocalDateTime cutoff = LocalDateTime.now(clock)
                .minusMinutes(properties.getScheduler().getNoShowGraceMinutes());
        List<Reservation> due = reservationRepository
                .findByStatusAndStartTimeLessThanEqualOrderByStartTimeAsc(ReservationStatus.CONFIRMED, cutoff);
        int transitioned = 0;
        for (Reservation candidate : due) {
            try {
                coreService.transition(
                        candidate.getId(),
                        null,
                        new TransitionReservationRequest(
                                ReservationStatus.NO_SHOW,
                                "Driver did not start session within grace period",
                                "scheduler"),
                        null);
                transitioned++;
            } catch (IllegalReservationTransitionException | ObjectOptimisticLockingFailureException ex) {
                log.debug("Skipping already transitioned reservation id={}: {}", candidate.getId(), ex.getMessage());
            }
        }
        return transitioned;
    }

    public int getExpiryJobRunCount() {
        return expiryJobRuns.get();
    }

    public int getNoShowJobRunCount() {
        return noShowJobRuns.get();
    }
}
