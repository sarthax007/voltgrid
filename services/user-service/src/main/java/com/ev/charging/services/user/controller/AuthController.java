package com.ev.charging.services.user.controller;

import com.ev.charging.services.user.dto.AuthResponse;
import com.ev.charging.services.user.dto.GoogleAuthRequest;
import com.ev.charging.services.user.dto.LoginRequest;
import com.ev.charging.services.user.dto.RefreshTokenRequest;
import com.ev.charging.services.user.dto.RegisterRequest;
import com.ev.charging.services.user.dto.UserProfileDto;
import com.ev.charging.services.user.security.AuthenticatedUserPrincipal;
import com.ev.charging.services.user.service.AuthService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;

    @PostMapping("/register")
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest req) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(req));
    }

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest req) {
        return authService.login(req);
    }

    @PostMapping("/google")
    public AuthResponse googleLogin(
            @RequestHeader(value = "X-Internal-Token", required = false) String internalToken,
            @Valid @RequestBody GoogleAuthRequest req) {
        return authService.authenticateWithGoogle(req, internalToken);
    }

    @PostMapping("/refresh")
    public AuthResponse refresh(@Valid @RequestBody RefreshTokenRequest req) {
        return authService.refresh(req);
    }

    @GetMapping("/me")
    public UserProfileDto me(@AuthenticationPrincipal AuthenticatedUserPrincipal principal) {
        return authService.getProfile(principal.userId());
    }
}
