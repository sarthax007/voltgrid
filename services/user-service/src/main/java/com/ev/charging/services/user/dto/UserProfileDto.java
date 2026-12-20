package com.ev.charging.services.user.dto;

import com.ev.charging.services.model.User;

import java.time.Instant;

public record UserProfileDto(
        Long id,
        String email,
        String username,
        String phone,
        User.Role role,
        Instant createdAt) {

    public static UserProfileDto from(User user) {
        return new UserProfileDto(
                user.getId(),
                user.getEmail(),
                user.getUsername(),
                user.getPhone(),
                user.getRole(),
                user.getCreatedAt());
    }
}
