package com.ev.charging.services.notification.service;

import com.ev.charging.services.notification.channel.NotificationChannelSender;
import com.ev.charging.services.notification.config.NotificationProperties;
import com.ev.charging.services.notification.dto.NotificationDto;
import com.ev.charging.services.notification.dto.TestNotificationRequest;
import com.ev.charging.services.notification.model.Notification;
import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.services.notification.model.Notification.DeliveryStatus;
import com.ev.charging.services.notification.repository.NotificationRepository;
import com.ev.charging.services.notification.service.NotificationTemplateService.RenderedNotification;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Persists notifications and coordinates independent per-channel delivery and retry scheduling.
 */
@Slf4j
@Service
public class NotificationDispatchService {

    private final NotificationRepository notificationRepository;
    private final NotificationProperties properties;
    private final Map<Channel, NotificationChannelSender> sendersByChannel;
    private final MeterRegistry meterRegistry;
    private final Counter retryRecoveredCounter;

    public NotificationDispatchService(
            NotificationRepository notificationRepository,
            NotificationProperties properties,
            List<NotificationChannelSender> senders,
            MeterRegistry meterRegistry) {
        this.notificationRepository = notificationRepository;
        this.properties = properties;
        this.sendersByChannel = new EnumMap<>(Channel.class);
        for (NotificationChannelSender sender : senders) {
            this.sendersByChannel.put(sender.channel(), sender);
        }
        this.meterRegistry = meterRegistry;
        this.retryRecoveredCounter = Counter.builder("voltgrid_notification_retry_recovered_total")
                .register(meterRegistry);
    }

    public List<NotificationDto> dispatchRendered(
            RenderedNotification rendered,
            String eventId,
            String correlationId,
            String sourceTopic) {
        List<NotificationDto> results = new ArrayList<>();
        for (Channel channel : rendered.channels()) {
            if (!isChannelConfiguredEnabled(channel)) {
                continue;
            }
            if (eventId != null && notificationRepository.existsByEventIdAndChannel(eventId, channel)) {
                continue;
            }
            Notification n = new Notification();
            n.setUserId(rendered.userId());
            n.setOperatorId(rendered.operatorId());
            n.setChannel(channel);
            n.setTemplateCode(rendered.templateCode());
            n.setSubject(rendered.subject());
            n.setBody(rendered.body());
            n.setStatus(DeliveryStatus.PENDING);
            n.setMaxRetries(properties.getRetry().getMaxRetries());
            n.setCorrelationId(correlationId);
            n.setEventId(eventId);
            n.setSourceTopic(sourceTopic);
            n = notificationRepository.save(n);

            results.add(NotificationDto.from(attemptSend(n, false)));
        }
        return results;
    }

    public NotificationDto dispatchDirect(TestNotificationRequest request, String traceId) {
        if ((request.userId() == null || request.userId().isBlank()) && request.operatorId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Either userId or operatorId is required");
        }
        Notification n = new Notification();
        n.setUserId(request.userId() != null && !request.userId().isBlank() ? request.userId().trim() : null);
        n.setOperatorId(request.operatorId());
        n.setChannel(request.channel());
        n.setTemplateCode(request.templateCode() != null && !request.templateCode().isBlank()
                ? request.templateCode().trim()
                : "MANUAL_TEST");
        n.setSubject(request.subject().trim());
        n.setBody(request.body().trim());
        n.setStatus(DeliveryStatus.PENDING);
        n.setMaxRetries(properties.getRetry().getMaxRetries());
        n.setCorrelationId(request.correlationId() != null && !request.correlationId().isBlank()
                ? request.correlationId().trim()
                : traceId);
        n.setSourceTopic("manual.test");
        n = notificationRepository.save(n);
        return NotificationDto.from(attemptSend(n, false));
    }

    public Notification attemptSend(Notification notification, boolean isRetry) {
        NotificationChannelSender sender = sendersByChannel.get(notification.getChannel());
        if (sender == null) {
            return recordFailure(notification, "No channel sender registered for " + notification.getChannel());
        }
        try {
            sender.send(notification);
            notification.setStatus(DeliveryStatus.SENT);
            notification.setSentAt(Instant.now());
            notification.setNextAttemptAt(null);
            notification.setLastError(null);
            Notification saved = notificationRepository.save(notification);
            meterRegistry.counter("voltgrid_notification_sent_total",
                    "channel", notification.getChannel().name()).increment();
            if (isRetry) {
                retryRecoveredCounter.increment();
            }
            return saved;
        } catch (RuntimeException ex) {
            return recordFailure(notification, ex.getMessage());
        }
    }

    private Notification recordFailure(Notification notification, String rawError) {
        int nextRetryCount = notification.getRetryCount() + 1;
        notification.setRetryCount(nextRetryCount);
        notification.setStatus(DeliveryStatus.FAILED);
        String msg = rawError != null && !rawError.isBlank() ? rawError : "Delivery failed";
        notification.setLastError(msg.length() > 490 ? msg.substring(0, 490) : msg);

        if (nextRetryCount < notification.getMaxRetries()) {
            notification.setNextAttemptAt(computeNextAttempt(nextRetryCount));
            log.warn("Notification id={} channel={} failed attempt {}/{}: {} — scheduled retry at {}",
                    notification.getId(), notification.getChannel(),
                    nextRetryCount, notification.getMaxRetries(),
                    notification.getLastError(), notification.getNextAttemptAt());
        } else {
            notification.setNextAttemptAt(null);
            log.error("Notification id={} channel={} exhausted {}/{} retries permanently: {}",
                    notification.getId(), notification.getChannel(),
                    nextRetryCount, notification.getMaxRetries(), notification.getLastError());
        }

        meterRegistry.counter("voltgrid_notification_failed_total",
                "channel", notification.getChannel().name()).increment();
        return notificationRepository.save(notification);
    }

    private Instant computeNextAttempt(int attempt) {
        long base = properties.getRetry().getBaseBackoffMs();
        long max = properties.getRetry().getMaxBackoffMs();
        long multiplier = 1L << Math.min(20, Math.max(0, attempt - 1));
        long delayMs = Math.min(max, base * multiplier);
        return Instant.now().plusMillis(delayMs);
    }

    public List<NotificationDto> queryNotifications(
            String userId,
            Long operatorId,
            Channel channel,
            DeliveryStatus status,
            Boolean unreadOnly) {
        List<Notification> rows;
        if (userId != null && !userId.isBlank()) {
            String trimmed = userId.trim();
            rows = channel != null
                    ? notificationRepository.findByUserIdAndChannelOrderByCreatedAtDescIdDesc(trimmed, channel)
                    : notificationRepository.findByUserIdOrderByCreatedAtDescIdDesc(trimmed);
        } else if (operatorId != null) {
            rows = channel != null
                    ? notificationRepository.findByOperatorIdAndChannelOrderByCreatedAtDescIdDesc(operatorId, channel)
                    : notificationRepository.findByOperatorIdOrderByCreatedAtDescIdDesc(operatorId);
        } else {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Query parameter userId or operatorId is required");
        }

        return rows.stream()
                .filter(n -> status == null || n.getStatus() == status)
                .filter(n -> unreadOnly == null || !unreadOnly || n.getReadAt() == null)
                .map(NotificationDto::from)
                .toList();
    }

    public NotificationDto markAsRead(Long id) {
        Notification notification = notificationRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Notification not found: " + id));
        if (notification.getReadAt() == null) {
            notification.setReadAt(Instant.now());
            notification = notificationRepository.save(notification);
        }
        return NotificationDto.from(notification);
    }

    private boolean isChannelConfiguredEnabled(Channel channel) {
        return switch (channel) {
            case EMAIL -> properties.getChannels().isEmailEnabled();
            case SMS -> properties.getChannels().isSmsEnabled();
            case PUSH -> properties.getChannels().isPushEnabled();
            case IN_APP -> properties.getChannels().isInAppEnabled();
        };
    }
}
