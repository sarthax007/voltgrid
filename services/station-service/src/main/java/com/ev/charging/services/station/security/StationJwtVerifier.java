package com.ev.charging.services.station.security;

import com.ev.charging.shared.config.VoltgridProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;

@Service
public class StationJwtVerifier {

    private final SecretKey signingKey;

    public StationJwtVerifier(VoltgridProperties properties) {
        this.signingKey = Keys.hmacShaKeyFor(
                properties.getSecurity().getJwtSecret().getBytes(StandardCharsets.UTF_8));
    }

    public StationUserPrincipal verifyAccessToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(signingKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String tokenType = claims.get("token_type", String.class);
            if (!"access".equals(tokenType)) {
                throw new BadCredentialsException("Invalid token type");
            }
            Long userId = Long.parseLong(claims.getSubject());
            String email = claims.get("email", String.class);
            String username = claims.get("username", String.class);
            String role = claims.get("role", String.class);
            return new StationUserPrincipal(userId, email, username, role);
        } catch (ExpiredJwtException ex) {
            throw new BadCredentialsException("Token has expired", ex);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new BadCredentialsException("Invalid authentication token", ex);
        }
    }
}
