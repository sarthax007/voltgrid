package com.ev.charging.bff.security;

import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.security.BffJwtService.BffPrincipal;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

@Component
@RequiredArgsConstructor
public class BffRequestContextResolver {

    private static final String BEARER_PREFIX = "Bearer ";

    private final BffJwtService jwtService;
    private final BffProperties properties;

    public BffRequestContext requireAuthenticated(HttpServletRequest request, String... allowedRoles) {
        String token = extractAccessToken(request);
        if (token == null || token.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Authentication required; please sign in");
        }
        BffPrincipal principal = jwtService.parseAccessToken(token);
        if (allowedRoles != null && allowedRoles.length > 0 && !principal.hasAnyRole(allowedRoles)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Insufficient permissions for this resource");
        }
        String traceId = resolveTraceId(request);
        String internalToken = jwtService.mintInternalToken(principal, traceId);
        String idempotencyKey = trimOrNull(request.getHeader("Idempotency-Key"));
        return new BffRequestContext(principal, token, internalToken, traceId, idempotencyKey);
    }

    public BffRequestContext resolveOptional(HttpServletRequest request) {
        String token = extractAccessToken(request);
        BffPrincipal principal = (token != null && !token.isBlank())
                ? jwtService.parseAccessToken(token)
                : null;
        String traceId = resolveTraceId(request);
        String internalToken = jwtService.mintInternalToken(principal, traceId);
        String idempotencyKey = trimOrNull(request.getHeader("Idempotency-Key"));
        return new BffRequestContext(principal, token, internalToken, traceId, idempotencyKey);
    }

    public String extractCookieValue(HttpServletRequest request, String cookieName) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (cookieName.equals(cookie.getName())
                    && cookie.getValue() != null
                    && !cookie.getValue().isBlank()) {
                return cookie.getValue().trim();
            }
        }
        return null;
    }

    public String resolveTraceId(HttpServletRequest request) {
        Object attr = request.getAttribute(TraceIdFilter.TRACE_ID_ATTR);
        if (attr instanceof String s && !s.isBlank()) {
            return s;
        }
        String header = request.getHeader(TraceIdFilter.TRACE_ID_HEADER);
        return (header != null && !header.isBlank()) ? header.trim() : UUID.randomUUID().toString();
    }

    public String requireIdempotencyKey(HttpServletRequest request) {
        String key = trimOrNull(request.getHeader("Idempotency-Key"));
        if (key == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Idempotency-Key header is required for this operation");
        }
        return key;
    }

    private String extractAccessToken(HttpServletRequest request) {
        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth != null && auth.startsWith(BEARER_PREFIX)) {
            String candidate = auth.substring(BEARER_PREFIX.length()).trim();
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        return extractCookieValue(request, properties.getAuth().getAccessCookieName());
    }

    private static String trimOrNull(String val) {
        return (val == null || val.isBlank()) ? null : val.trim();
    }
}
