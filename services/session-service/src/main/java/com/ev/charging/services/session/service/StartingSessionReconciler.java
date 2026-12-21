package com.ev.charging.services.session.service;

import com.ev.charging.services.session.client.SessionDownstreamClients;
import com.ev.charging.services.session.client.SessionDownstreamClients.OperatorChargerStatus;
import com.ev.charging.services.session.config.SessionProperties;
import com.ev.charging.services.session.model.Session;
import com.ev.charging.services.session.model.Session.SessionStatus;
import com.ev.charging.services.session.repository.SessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reconciles sessions stuck in {@code STARTING} beyond {@code session.starting-timeout-seconds}:
 * polls the operator adapter and either promotes confirmed {@code CHARGING} sessions or marks timed-out
 * sessions as {@code FAILED}.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StartingSessionReconciler {

    private final SessionRepository sessionRepository;
    private final SessionDownstreamClients downstreamClients;
    private final SessionLifecycleService sessionLifecycleService;
    private final SessionProperties properties;

    @Scheduled(fixedDelayString = "${session.scheduler.reconcile-poll-ms:15000}")
    @SchedulerLock(
            name = "session_starting_reconciler",
            lockAtLeastFor = "${session.scheduler.lock-at-least:PT2S}",
            lockAtMostFor = "PT1M")
    public void scheduledReconcile() {
        if (!properties.getScheduler().isEnabled()) {
            return;
        }
        reconcileStuckStartingSessions();
    }

    public ReconcileOutcome reconcileStuckStartingSessions() {
        Instant cutoff = Instant.now().minusSeconds(properties.getStartingTimeoutSeconds());
        List<Session> stuck = sessionRepository.findByStatusAndStartedAtBefore(SessionStatus.STARTING, cutoff);
        int promoted = 0;
        int failed = 0;

        for (Session session : stuck) {
            String traceId = "reconcile-" + UUID.randomUUID();
            try {
                OperatorChargerStatus status = downstreamClients.getOperatorChargerStatus(
                        session.getChargerId(), session.getOperatorCode(), traceId);
                if (status != null && "CHARGING".equalsIgnoreCase(status.status())) {
                    sessionLifecycleService.confirmSessionStartedById(session.getId(), traceId);
                    promoted++;
                } else {
                    String currentStatus = status != null ? status.status() : "UNREACHABLE";
                    sessionLifecycleService.failStartingSession(
                            session.getId(),
                            "Timed out in STARTING; operator reported charger status=" + currentStatus,
                            traceId);
                    failed++;
                }
            } catch (Exception ex) {
                log.warn("Reconciler failed polling charger={} for session={}: {}",
                        session.getChargerId(), session.getId(), ex.getMessage());
                sessionLifecycleService.failStartingSession(
                        session.getId(),
                        "Timed out in STARTING; operator poll failed: " + ex.getMessage(),
                        traceId);
                failed++;
            }
        }
        return new ReconcileOutcome(stuck.size(), promoted, failed);
    }

    public record ReconcileOutcome(int inspected, int promotedToCharging, int failed) {
    }
}
