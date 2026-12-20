package com.ev.charging.services.user.security;

import com.ev.charging.services.model.User;

public record AuthenticatedUserPrincipal(
        Long userId,
        String email,
        String username,
        User.Role role) {
}
