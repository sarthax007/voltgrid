package com.ev.charging.bff.ratelimit;

import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.ratelimit.RedisTokenBucketRateLimiter.RateLimitDecision;
import com.ev.charging.bff.ratelimit.RedisTokenBucketRateLimiter.RouteGroup;
import com.ev.charging.bff.security.BffJwtService;
import com.ev.charging.bff.security.TraceIdFilter;
import com.ev.charging.shared.model.ErrorBody;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Enforces Redis token-bucket rate limits per route group across {@code /api/v1/bff/**},
 * setting {@code X-RateLimit-Remaining} and returning {@code 429 Too Many Requests}
 * with {@code Retry-After} and a normalized {@link ErrorBody} when exhausted.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private static final String BFF_PREFIX = "/api/v1/bff";

    private final RedisTokenBucketRateLimiter rateLimiter;
    private final BffJwtService jwtService;
    private final BffProperties properties;
    private final ObjectMapper objectMapper;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null || !path.startsWith(BFF_PREFIX)) {
            return true;
        }
        return HttpMethod.OPTIONS.matches(request.getMethod());
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        RouteGroup routeGroup = classifyRoute(request);
        String subject = resolveSubjectKey(request);
        RateLimitDecision decision = rateLimiter.checkAllowed(routeGroup, subject);

        response.setHeader("X-RateLimit-Limit", String.valueOf(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));
        response.setHeader("X-RateLimit-Policy", routeGroup.name());

        if (!decision.allowed()) {
            long retryAfter = Math.max(1L, decision.retryAfterSeconds());
            String traceId = resolveTraceId(request);
            response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            ErrorBody body = new ErrorBody(
                    "RATE_LIMIT_EXCEEDED",
                    "Rate limit exceeded; please retry after " + retryAfter + " seconds",
                    traceId);
            response.getWriter().write(objectMapper.writeValueAsString(body));
            return;
        }

        filterChain.doFilter(request, response);
    }

    private RouteGroup classifyRoute(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.startsWith(BFF_PREFIX + "/auth")) {
            return RouteGroup.AUTH;
        }
        if (path.startsWith(BFF_PREFIX + "/stream")) {
            return RouteGroup.STREAM;
        }
        String method = request.getMethod();
        if (HttpMethod.POST.matches(method)
                || HttpMethod.PUT.matches(method)
                || HttpMethod.PATCH.matches(method)
                || HttpMethod.DELETE.matches(method)) {
            return RouteGroup.MUTATION;
        }
        return RouteGroup.READ;
    }

    private String resolveSubjectKey(HttpServletRequest request) {
        String token = extractAccessToken(request);
        if (token != null) {
            try {
                return "user:" + jwtService.parseAccessToken(token).userId();
            } catch (RuntimeException ignored) {
                // Invalid/expired token falls back cleanly to client IP bucket
            }
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].trim();
            if (!first.isBlank()) {
                return "ip:" + first;
            }
        }
        String remote = request.getRemoteAddr();
        return "ip:" + (remote != null && !remote.isBlank() ? remote : "unknown");
    }

    private String extractAccessToken(HttpServletRequest request) {
        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth != null && auth.startsWith("Bearer ")) {
            String candidate = auth.substring(7).trim();
            if (!candidate.isBlank()) {
                return candidate;
            }
        }
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        String cookieName = properties.getAuth().getAccessCookieName();
        for (Cookie c : cookies) {
            if (cookieName.equals(c.getName()) && c.getValue() != null && !c.getValue().isBlank()) {
                return c.getValue().trim();
            }
        }
        return null;
    }

    private static String resolveTraceId(HttpServletRequest request) {
        Object attr = request.getAttribute(TraceIdFilter.TRACE_ID_ATTR);
        if (attr instanceof String s && !s.isBlank()) {
            return s;
        }
        String h = request.getHeader(TraceIdFilter.TRACE_ID_HEADER);
        return (h != null && !h.isBlank()) ? h.trim() : UUID.randomUUID().toString();
    }
}
