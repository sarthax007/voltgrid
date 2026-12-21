package com.ev.charging.services.notification.service;

import com.ev.charging.services.notification.config.NotificationProperties;
import com.ev.charging.services.notification.model.Notification;
import com.ev.charging.services.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * ShedLock-protected background worker that retries transiently failed notifications
 * using {@code FOR UPDATE SKIP LOCKED} without blocking healthy deliveries.
 */
@Component
@RequiredArgsConstructor
public class NotificationRetryWorker {

    private final NotificationRepository notificationRepository;
    private final NotificationDispatchService dispatchService;
    private final NotificationProperties properties;

    @Scheduled(
            initialDelayString = "${notification.retry.initial-delay-ms:500}",
            fixedDelayString = "${notification.retry.poll-ms:5000}")
    @SchedulerLock(
            name = "notification_retry_worker",
            lockAtLeastFor = "${notification.retry.lock-at-least:PT2S}",
            lockAtMostFor = "PT2M")
    @Transactional
    public void scheduledRetry() {
        if (!properties.getRetry().isEnabled()) {
            return;
        }
        processDueRetries();
    }

    @Transactional
    public int processDueRetries() {
        List<Notification> due = notificationRepository.claimDueRetries(
                Instant.now(), properties.getRetry().getBatchSize());
        for (Notification notification : due) {
            dispatchService.attemptSend(notification, true);
        }
        return due.size();
    }
}
