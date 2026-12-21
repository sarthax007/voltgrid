package com.ev.charging.services.notification.controller;

import com.ev.charging.services.notification.dto.NotificationDto;
import com.ev.charging.services.notification.dto.TestNotificationRequest;
import com.ev.charging.services.notification.model.Notification.Channel;
import com.ev.charging.services.notification.model.Notification.DeliveryStatus;
import com.ev.charging.services.notification.service.NotificationDispatchService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/notifications", "/v1/notifications"})
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationDispatchService dispatchService;

    @GetMapping
    public List<NotificationDto> listNotifications(
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) Long operatorId,
            @RequestParam(required = false) Channel channel,
            @RequestParam(required = false) DeliveryStatus status,
            @RequestParam(required = false) Boolean unreadOnly) {
        return dispatchService.queryNotifications(userId, operatorId, channel, status, unreadOnly);
    }

    @PostMapping("/{id}/read")
    public NotificationDto markRead(@PathVariable Long id) {
        return dispatchService.markAsRead(id);
    }

    @PostMapping("/test")
    public ResponseEntity<NotificationDto> sendTestNotification(
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId,
            @Valid @RequestBody TestNotificationRequest request) {
        String resolvedTrace = (traceId == null || traceId.isBlank())
                ? UUID.randomUUID().toString()
                : traceId.trim();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(dispatchService.dispatchDirect(request, resolvedTrace));
    }
}
