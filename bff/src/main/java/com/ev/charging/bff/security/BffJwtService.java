package com.ev.charging.bff.security;

import com.ev.charging.shared.config.VoltgridProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Validates inbound driver/operator access JWTs and mints short-lived signed
 * {@code X-Internal-Token} headers for downstream service calls.
 */
@Service
public class BffJwtService {

    private static final String TOKEN_TYPE_ACCESS = "access";

    private final SecretKey accessSigningKey;
    private final SecretKey internalSigningKey;

    public BffJwtService(VoltgridProperties properties) {
        this.accessSigningKey = Keys.hmacShaKeyFor(
                properties.getSecurity().getJwtSecret().getBytes(StandardCharsets.UTF_8));
        this.internalSigningKey = Keys.hmacShaKeyFor(
                properties.getSecurity().getInternalTokenSecret().getBytes(StandardCharsets.UTF_8));
    }

    public BffPrincipal parseAccessToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(accessSigningKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String tokenType = claims.get("token_type", String.class);
            if (tokenType != null && !TOKEN_TYPE_ACCESS.equals(tokenType)) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token type");
            }
            String subject = claims.getSubject();
            if (subject == null || subject.isBlank()) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token missing subject");
            }
            String role = claims.get("role", String.class);
            if (role == null || role.isBlank()) {
                role = "DRIVER";
            }
            return new BffPrincipal(
                    subject.trim(),
                    claims.get("email", String.class),
                    claims.get("username", String.class),
                    role.trim().toUpperCase(),
                    token);
        } catch (ExpiredJwtException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expired; please log in again");
        } catch (JwtException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authentication token");
        }
    }

    public String mintInternalToken(BffPrincipal principal, String traceId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer("voltgrid-bff")
                .subject(principal != null ? principal.userId() : "anonymous")
                .claim("role", principal != null ? principal.role() : "ANONYMOUS")
                .claim("traceId", traceId)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(120L)))
                .signWith(internalSigningKey)
                .compact();
    }

    public record BffPrincipal(
            String userId,
            String email,
            String username,
            String role,
            String rawAccessToken) {

        public boolean hasAnyRole(String... roles) {
            for (String candidate : roles) {
                if (candidate.equalsIgnoreCase(role)) {
                    return true;
                }
            }
            return false;
        }
    }
}
