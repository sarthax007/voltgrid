package com.ev.charging.bff.security;

import com.ev.charging.bff.config.BffProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Cryptographically verifies Google Identity Services RS256 ID tokens against Google JWKS.
 */
@Service
public class GoogleIdTokenVerifier {

    private static final Set<String> VALID_ISSUERS = Set.of(
            "https://accounts.google.com",
            "accounts.google.com");

    private final BffProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final AtomicReference<CachedJwks> jwksCache = new AtomicReference<>();

    public GoogleIdTokenVerifier(
            BffProperties properties,
            ObjectMapper objectMapper,
            RestClient.Builder builder) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClient = builder.clone().build();
    }

    public VerifiedGoogleUser verify(String idToken) {
        String configuredClientId = properties.getAuth().getGoogleClientId();
        if (configuredClientId == null || configuredClientId.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Google Sign-In is not configured on the server (missing GOOGLE_CLIENT_ID)");
        }
        if (idToken == null || idToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Google ID token is required");
        }

        String trimmedToken = idToken.trim();
        String kid = extractKidFromHeader(trimmedToken);
        PublicKey publicKey = resolveKey(kid);

        Claims claims;
        try {
            claims = Jwts.parser()
                    .verifyWith(publicKey)
                    .build()
                    .parseSignedClaims(trimmedToken)
                    .getPayload();
        } catch (JwtException | IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Invalid or expired Google ID token");
        }

        String issuer = claims.getIssuer();
        if (issuer == null || !VALID_ISSUERS.contains(issuer)) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Invalid Google token issuer");
        }

        if (!audienceMatches(claims.get("aud"), configuredClientId.trim())) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Google token audience does not match client ID");
        }

        String email = claims.get("email", String.class);
        if (email == null || email.isBlank() || !isEmailVerified(claims.get("email_verified"))) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Google account email is missing or unverified");
        }

        String subject = claims.getSubject();
        if (subject == null || subject.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Google token missing subject identifier");
        }

        String name = claims.get("name", String.class);
        return new VerifiedGoogleUser(subject, email.trim(), true, name);
    }

    private String extractKidFromHeader(String jwt) {
        String[] parts = jwt.split("\\.");
        if (parts.length != 3) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Malformed Google ID token");
        }
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(parts[0]);
            JsonNode header = objectMapper.readTree(new String(decoded, StandardCharsets.UTF_8));
            String kid = header.path("kid").asText("");
            if (kid.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "Google ID token header missing key ID");
            }
            return kid;
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Invalid Google ID token header");
        }
    }

    private PublicKey resolveKey(String kid) {
        CachedJwks cached = jwksCache.get();
        Instant now = Instant.now();
        if (cached != null && now.isBefore(cached.expiresAt()) && cached.keys().containsKey(kid)) {
            return cached.keys().get(kid);
        }
        CachedJwks refreshed = fetchJwks();
        jwksCache.set(refreshed);
        PublicKey key = refreshed.keys().get(kid);
        if (key == null) {
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED, "Unable to match Google signing key");
        }
        return key;
    }

    private CachedJwks fetchJwks() {
        String jwksUri = properties.getAuth().getGoogleJwksUri();
        try {
            String rawJson = restClient.get()
                    .uri(jwksUri)
                    .retrieve()
                    .body(String.class);
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode keysNode = root.path("keys");
            Map<String, PublicKey> keys = new HashMap<>();
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            if (keysNode.isArray()) {
                for (JsonNode item : keysNode) {
                    if (!"RSA".equalsIgnoreCase(item.path("kty").asText())) {
                        continue;
                    }
                    String kid = item.path("kid").asText("");
                    String nStr = item.path("n").asText("");
                    String eStr = item.path("e").asText("");
                    if (kid.isBlank() || nStr.isBlank() || eStr.isBlank()) {
                        continue;
                    }
                    BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(nStr));
                    BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(eStr));
                    PublicKey publicKey = keyFactory.generatePublic(
                            new RSAPublicKeySpec(modulus, exponent));
                    keys.put(kid, publicKey);
                }
            }
            if (keys.isEmpty()) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "Google JWKS contained no signing keys");
            }
            Instant expiresAt = Instant.now().plusSeconds(
                    properties.getAuth().getJwksCacheMinutes() * 60L);
            return new CachedJwks(keys, expiresAt);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to retrieve Google OAuth signing keys");
        }
    }

    private static boolean audienceMatches(Object audClaim, String expectedClientId) {
        if (audClaim instanceof String single) {
            return expectedClientId.equals(single);
        }
        if (audClaim instanceof Collection<?> multi) {
            for (Object entry : multi) {
                if (expectedClientId.equals(String.valueOf(entry))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isEmailVerified(Object claim) {
        if (claim instanceof Boolean bool) {
            return bool;
        }
        if (claim instanceof String str) {
            return Boolean.parseBoolean(str);
        }
        return false;
    }

    private record CachedJwks(Map<String, PublicKey> keys, Instant expiresAt) {
    }

    public record VerifiedGoogleUser(
            String subject,
            String email,
            boolean emailVerified,
            String name) {
    }
}
