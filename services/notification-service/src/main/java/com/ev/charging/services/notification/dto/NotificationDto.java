package com.ev.charging.services.notification.dto;

import com.ev.charging.services.notification.model.Notification;
import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.services.notification.model.Notification.DeliveryStatus;

import java.time.Instant;

public record NotificationDto(
        Long id,
        String userId,
        Long operatorId,
        Channel channel,
        String templateCode,
        String subject,
        String body,
        DeliveryStatus status,
        int retryCount,
        int maxRetries,
        Instant nextAttemptAt,
        String lastError,
        String correlationId,
        String eventId,
        String sourceTopic,
        Instant readAt,
        Instant sentAt,
        Instant createdAt) {

    public static NotificationDto from(Notification n) {
        return new NotificationDto(
                n.getId(),
                n.getUserId(),
                n.getOperatorId(),
                n.getChannel(),
                n.getTemplateCode(),
                n.getSubject(),
                n.getBody(),
                n.getStatus(),
                n.getRetryCount(),
                n.getMaxRetries(),
                n.getNextAttemptAt(),
                n.getLastError(),
                n.getCorrelationId(),
                n.getEventId(),
                n.getSourceTopic(),
                n.getReadAt(),
                n.getSentAt(),
                n.getCreatedAt());
    }
}
