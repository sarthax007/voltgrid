package com.ev.charging.services.user.dto;

import com.ev.charging.services.model.User;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record GoogleAuthRequest(
        @NotBlank(message = "email is required")
        @Email(message = "email must be valid")
        String email,
        String name,
        String googleSub,
        User.Role role
) {
}
