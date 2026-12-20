package com.ev.charging.services.user.security;

import com.ev.charging.services.model.User;
import com.ev.charging.shared.config.VoltgridProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Signs and verifies short-lived JWT access tokens and longer-lived refresh tokens.
 */
@Service
public class JwtTokenService {

    public static final String TOKEN_TYPE_ACCESS = "access";
    public static final String TOKEN_TYPE_REFRESH = "refresh";

    private final SecretKey signingKey;
    private final long accessTokenTtlSeconds;
    private final long refreshTokenTtlSeconds;

    public JwtTokenService(
            VoltgridProperties properties,
            @Value("${user.auth.access-token-ttl-seconds:900}") long accessTokenTtlSeconds,
            @Value("${user.auth.refresh-token-ttl-seconds:604800}") long refreshTokenTtlSeconds) {
        this.signingKey = Keys.hmacShaKeyFor(
                properties.getSecurity().getJwtSecret().getBytes(StandardCharsets.UTF_8));
        this.accessTokenTtlSeconds = accessTokenTtlSeconds;
        this.refreshTokenTtlSeconds = refreshTokenTtlSeconds;
    }

    public String generateAccessToken(User user) {
        return generateToken(user, TOKEN_TYPE_ACCESS, accessTokenTtlSeconds);
    }

    public String generateRefreshToken(User user) {
        return generateToken(user, TOKEN_TYPE_REFRESH, refreshTokenTtlSeconds);
    }

    public String generateToken(User user, String tokenType, long ttlSeconds) {
        Instant now = Instant.now();
        Instant expiresAt = now.plusSeconds(ttlSeconds);
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(user.getId().toString())
                .claim("email", user.getEmail())
                .claim("username", user.getUsername())
                .claim("role", user.getRole().name())
                .claim("token_type", tokenType)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(signingKey)
                .compact();
    }

    public AuthenticatedUserPrincipal parseAccessToken(String token) {
        Claims claims = parseAndValidate(token, TOKEN_TYPE_ACCESS);
        return toPrincipal(claims);
    }

    public Long parseRefreshTokenUserId(String token) {
        Claims claims = parseAndValidate(token, TOKEN_TYPE_REFRESH);
        return Long.parseLong(claims.getSubject());
    }

    public long getAccessTokenTtlSeconds() {
        return accessTokenTtlSeconds;
    }

    private Claims parseAndValidate(String token, String expectedType) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String tokenType = claims.get("token_type", String.class);
            if (!expectedType.equals(tokenType)) {
                throw new JwtAuthenticationException("Invalid token type");
            }
            return claims;
        } catch (ExpiredJwtException ex) {
            throw new JwtAuthenticationException("Token has expired", ex);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new JwtAuthenticationException("Invalid authentication token", ex);
        }
    }

    private AuthenticatedUserPrincipal toPrincipal(Claims claims) {
        Long userId = Long.parseLong(claims.getSubject());
        String email = claims.get("email", String.class);
        String username = claims.get("username", String.class);
        User.Role role = User.Role.valueOf(claims.get("role", String.class));
        return new AuthenticatedUserPrincipal(userId, email, username, role);
    }
}
