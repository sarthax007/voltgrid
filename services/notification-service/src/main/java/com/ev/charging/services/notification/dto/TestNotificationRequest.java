package com.ev.charging.services.notification.dto;

import com.ev.charging.services.notification.model.Notification.Channel;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record TestNotificationRequest(
        String userId,
        Long operatorId,
        @NotNull Channel channel,
        String templateCode,
        @NotBlank String subject,
        @NotBlank String body,
        String correlationId) {
}
