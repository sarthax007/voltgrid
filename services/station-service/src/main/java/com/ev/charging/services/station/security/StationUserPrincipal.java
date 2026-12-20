package com.ev.charging.services.station.security;

public record StationUserPrincipal(
        Long userId,
        String email,
        String username,
        String role) {

    public boolean isAdmin() {
        return "ADMIN".equals(role);
    }
}
