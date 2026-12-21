package com.ev.charging.bff.controller;

import com.ev.charging.bff.security.BffRequestContext;
import com.ev.charging.bff.security.BffRequestContextResolver;
import com.ev.charging.bff.sse.SseSubscriptionHub;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1/bff/stream")
@RequiredArgsConstructor
public class BffStreamController {

    private final SseSubscriptionHub sseHub;
    private final BffRequestContextResolver contextResolver;

    @GetMapping(
            value = "/stations/{stationId}",
            produces = {MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.APPLICATION_JSON_VALUE})
    public SseEmitter streamStationStatus(
            @PathVariable Long stationId,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.resolveOptional(request);
        String userId = ctx.principal() != null ? ctx.principal().userId() : null;
        return sseHub.subscribeStation(stationId, userId);
    }

    @GetMapping(
            value = "/sessions/{sessionId}",
            produces = {MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.APPLICATION_JSON_VALUE})
    public SseEmitter streamSessionTelemetry(
            @PathVariable Long sessionId,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        return sseHub.subscribeSession(sessionId, ctx.principal().userId());
    }
}
