package com.ev.charging.services.user.service;

import com.ev.charging.services.model.User;
import com.ev.charging.services.repository.UserRepository;
import com.ev.charging.services.service.UserService;
import com.ev.charging.services.user.dto.AuthResponse;
import com.ev.charging.services.user.dto.LoginRequest;
import com.ev.charging.services.user.dto.RefreshTokenRequest;
import com.ev.charging.services.user.dto.RegisterRequest;
import com.ev.charging.services.user.dto.UserProfileDto;
import com.ev.charging.services.user.security.JwtAuthenticationException;
import com.ev.charging.services.user.security.JwtTokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserService userService;
    private final UserRepository userRepository;
    private final JwtTokenService jwtTokenService;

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
