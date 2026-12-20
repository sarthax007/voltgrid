package com.ev.charging.services.user.controller;

import com.ev.charging.services.user.dto.UserProfileDto;
import com.ev.charging.services.user.security.AuthenticatedUserPrincipal;
import com.ev.charging.services.user.service.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class RoleCheckController {

    private final AuthService authService;

    @GetMapping("/v1/operator/dashboard")
    @PreAuthorize("hasAnyRole('OPERATOR', 'ADMIN')")
    public Map<String, Object> operatorDashboard(@AuthenticationPrincipal AuthenticatedUserPrincipal principal) {
        return Map.of(
                "operatorUserId", principal.userId(),
                "role", principal.role().name(),
                "status", "OPERATOR_ACCESS_GRANTED");
    }

    @GetMapping("/v1/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    public List<UserProfileDto> adminListUsers() {
        return authService.listAllUsers();
    }
}
