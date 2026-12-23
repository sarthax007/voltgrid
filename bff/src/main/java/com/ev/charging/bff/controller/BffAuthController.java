package com.ev.charging.bff.controller;

import com.ev.charging.bff.client.BffDownstreamGateway;
import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.dto.BffViews.BffAuthSessionResponse;
import com.ev.charging.bff.dto.DownstreamViews.AuthTokenView;
import com.ev.charging.bff.dto.DownstreamViews.UserProfileView;
import com.ev.charging.bff.security.BffJwtService;
import com.ev.charging.bff.security.BffRequestContext;
import com.ev.charging.bff.security.BffRequestContextResolver;
import com.ev.charging.bff.security.GoogleIdTokenVerifier;
import com.ev.charging.bff.security.GoogleIdTokenVerifier.VerifiedGoogleUser;
import com.ev.charging.bff.sse.SseSubscriptionHub;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/bff/auth")
@RequiredArgsConstructor
public class BffAuthController {

    private final BffDownstreamGateway gateway;
    private final BffRequestContextResolver contextResolver;
    private final BffJwtService bffJwtService;
    private final GoogleIdTokenVerifier googleIdTokenVerifier;
    private final BffProperties properties;
    private final SseSubscriptionHub sseSubscriptionHub;

    @PostMapping("/register")
    public ResponseEntity<BffAuthSessionResponse> register(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String traceId = contextResolver.resolveTraceId(request);
        AuthTokenView tokens = gateway.register(body, traceId);
        writeAuthCookies(response, tokens);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new BffAuthSessionResponse(true, true, tokens.expiresInSeconds(), tokens.user()));
    }

    @PostMapping("/login")
    public BffAuthSessionResponse login(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String traceId = contextResolver.resolveTraceId(request);
        AuthTokenView tokens = gateway.login(body, traceId);
        writeAuthCookies(response, tokens);
        return new BffAuthSessionResponse(true, true, tokens.expiresInSeconds(), tokens.user());
    }

    @PostMapping("/google")
    public BffAuthSessionResponse googleLogin(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String traceId = contextResolver.resolveTraceId(request);
        Object rawToken = body.containsKey("idToken") ? body.get("idToken") : body.get("credential");
        String idToken = rawToken != null ? String.valueOf(rawToken) : "";
        String requestedRole = body.get("role") != null ? String.valueOf(body.get("role")) : "DRIVER";

        VerifiedGoogleUser verified = googleIdTokenVerifier.verify(idToken);
        String internalToken = bffJwtService.mintInternalToken(null, traceId);
        AuthTokenView tokens = gateway.authenticateGoogle(
                verified.email(),
                verified.name(),
                verified.subject(),
                requestedRole,
                internalToken,
                traceId);
        writeAuthCookies(response, tokens);
        return new BffAuthSessionResponse(true, true, tokens.expiresInSeconds(), tokens.user());
    }

    @PostMapping("/refresh")
    public BffAuthSessionResponse refresh(
            @RequestBody(required = false) Map<String, String> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String traceId = contextResolver.resolveTraceId(request);
        String refreshToken = contextResolver.extractCookieValue(
                request, properties.getAuth().getRefreshCookieName());
        if ((refreshToken == null || refreshToken.isBlank()) && body != null) {
            refreshToken = body.get("refreshToken");
        }
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Refresh token missing");
        }
        AuthTokenView tokens = gateway.refresh(refreshToken, traceId);
        writeAuthCookies(response, tokens);
        return new BffAuthSessionResponse(true, true, tokens.expiresInSeconds(), tokens.user());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        try {
            BffRequestContext ctx = contextResolver.resolveOptional(request);
            if (ctx.principal() != null) {
                sseSubscriptionHub.closeForUser(ctx.principal().userId());
            }
        } catch (RuntimeException ignored) {
            // Expired/invalid token still clears cookies cleanly
        }
        clearCookie(response, properties.getAuth().getAccessCookieName());
        clearCookie(response, properties.getAuth().getRefreshCookieName());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public UserProfileView me(HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        return gateway.getMe(ctx);
    }

    private void writeAuthCookies(HttpServletResponse response, AuthTokenView tokens) {
        BffProperties.Auth cfg = properties.getAuth();
        if (tokens.accessToken() != null && !tokens.accessToken().isBlank()) {
            ResponseCookie access = ResponseCookie.from(cfg.getAccessCookieName(), tokens.accessToken())
                    .httpOnly(true)
                    .secure(cfg.isCookieSecure())
                    .sameSite(cfg.getCookieSameSite())
                    .path("/")
                    .maxAge(cfg.getAccessCookieMaxAgeSeconds())
                    .build();
            response.addHeader(HttpHeaders.SET_COOKIE, access.toString());
        }
        if (tokens.refreshToken() != null && !tokens.refreshToken().isBlank()) {
            ResponseCookie refresh = ResponseCookie.from(cfg.getRefreshCookieName(), tokens.refreshToken())
                    .httpOnly(true)
                    .secure(cfg.isCookieSecure())
                    .sameSite(cfg.getCookieSameSite())
                    .path("/")
                    .maxAge(cfg.getRefreshCookieMaxAgeSeconds())
                    .build();
            response.addHeader(HttpHeaders.SET_COOKIE, refresh.toString());
        }
    }

    private void clearCookie(HttpServletResponse response, String name) {
        BffProperties.Auth cfg = properties.getAuth();
        ResponseCookie cleared = ResponseCookie.from(name, "")
                .httpOnly(true)
                .secure(cfg.isCookieSecure())
                .sameSite(cfg.getCookieSameSite())
                .path("/")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cleared.toString());
    }
}
