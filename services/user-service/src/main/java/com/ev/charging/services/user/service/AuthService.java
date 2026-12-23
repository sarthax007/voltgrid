package com.ev.charging.services.user.service;

import com.ev.charging.services.model.User;
import com.ev.charging.services.repository.UserRepository;
import com.ev.charging.services.service.UserService;
import com.ev.charging.services.user.dto.AuthResponse;
import com.ev.charging.services.user.dto.GoogleAuthRequest;
import com.ev.charging.services.user.dto.LoginRequest;
import com.ev.charging.services.user.dto.RefreshTokenRequest;
import com.ev.charging.services.user.dto.RegisterRequest;
import com.ev.charging.services.user.dto.UserProfileDto;
import com.ev.charging.services.user.security.JwtAuthenticationException;
import com.ev.charging.services.user.security.JwtTokenService;
import com.ev.charging.shared.config.VoltgridProperties;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthService {

    private final UserService userService;
    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;
    private final SecretKey internalSigningKey;

    public AuthService(
            UserService userService,
            UserRepository userRepository,
            JwtTokenService jwtTokenService,
            VoltgridProperties properties) {
        this.userService = userService;
        this.userRepository = userRepository;
        this.jwtTokenService = jwtTokenService;
        this.internalSigningKey = Keys.hmacShaKeyFor(
                properties.getSecurity().getInternalTokenSecret().getBytes(StandardCharsets.UTF_8));
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        User.Role role = request.role() == null ? User.Role.DRIVER : request.role();
        if (role == User.Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Self-registration as ADMIN is not permitted");
        }
        User created = userService.register(
                request.email().trim().toLowerCase(),
                request.password(),
                role,
                request.username().trim(),
                request.phone());
        return issueTokens(created);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        User user = userService.login(request.identifier().trim(), request.password());
        return issueTokens(user);
    }

    @Transactional
    public AuthResponse authenticateWithGoogle(GoogleAuthRequest request, String internalToken) {
        verifyInternalBffToken(internalToken);
        String normalizedEmail = request.email().trim().toLowerCase(Locale.ROOT);
        User existing = userRepository.findByEmail(normalizedEmail);
        if (existing != null) {
            return issueTokens(existing);
        }

        User.Role targetRole = request.role() == User.Role.OPERATOR
                ? User.Role.OPERATOR
                : User.Role.DRIVER;
        String baseUsername = sanitizeUsername(request.name(), normalizedEmail);
        String uniqueUsername = resolveUniqueUsername(baseUsername);
        String generatedPassword = "VgOAuth!" + UUID.randomUUID() + "-" + UUID.randomUUID();

        User created = userService.register(
                normalizedEmail,
                generatedPassword,
                targetRole,
                uniqueUsername,
                null);
        return issueTokens(created);
    }

    private void verifyInternalBffToken(String internalToken) {
        if (internalToken == null || internalToken.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Missing BFF internal token");
        }
        try {
            Jwts.parser()
                    .verifyWith(internalSigningKey)
                    .requireIssuer("voltgrid-bff")
                    .build()
                    .parseSignedClaims(internalToken.trim());
        } catch (JwtException | IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid BFF internal token");
        }
    }

    private String sanitizeUsername(String displayName, String email) {
        String source = (displayName != null && !displayName.isBlank())
                ? displayName
                : email.substring(0, Math.max(1, email.indexOf('@')));
        String cleaned = source.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_+|_+$", "");
        if (cleaned.length() < 3) {
            cleaned = "vg_user_" + cleaned;
        }
        return cleaned.length() > 32 ? cleaned.substring(0, 32) : cleaned;
    }

    private String resolveUniqueUsername(String baseUsername) {
        if (userRepository.findByUsername(baseUsername) == null) {
            return baseUsername;
        }
        for (int attempt = 1; attempt <= 20; attempt++) {
            String suffix = "_" + UUID.randomUUID().toString().substring(0, 4);
            String truncated = baseUsername.length() > 26 ? baseUsername.substring(0, 26) : baseUsername;
            String candidate = truncated + suffix;
            if (userRepository.findByUsername(candidate) == null) {
                return candidate;
            }
        }
        return "vg_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    @Transactional(readOnly = true)
    public AuthResponse refresh(RefreshTokenRequest request) {
        Long userId = jwtTokenService.parseRefreshTokenUserId(request.refreshToken());
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new JwtAuthenticationException("User no longer exists"));
        return issueTokens(user);
    }

    @Transactional(readOnly = true)
    public UserProfileDto getProfile(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
        return UserProfileDto.from(user);
    }

    @Transactional(readOnly = true)
    public List<UserProfileDto> listAllUsers() {
        return userRepository.findAll().stream()
                .map(UserProfileDto::from)
                .toList();
    }

    private AuthResponse issueTokens(User user) {
        String accessToken = jwtTokenService.generateAccessToken(user);
        String refreshToken = jwtTokenService.generateRefreshToken(user);
        return new AuthResponse(
                accessToken,
                refreshToken,
                "Bearer",
                jwtTokenService.getAccessTokenTtlSeconds(),
                UserProfileDto.from(user));
    }
}
