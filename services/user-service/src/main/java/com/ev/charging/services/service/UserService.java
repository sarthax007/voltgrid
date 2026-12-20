package com.ev.charging.services.service;

import com.ev.charging.services.model.User;
import com.ev.charging.services.model.User.Role;
import com.ev.charging.services.repository.UserRepository;
import com.ev.charging.services.user.security.AuthenticatedUserPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public User register(String email, String rawPassword, Role role, String username) {
        return register(email, rawPassword, role, username, null);
    }

    @Transactional
    public User register(String email, String rawPassword, Role role, String username, String phone) {
        if (userRepository.findByEmail(email) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Email is already registered");
        }
        if (userRepository.findByUsername(username) != null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username is already taken");
        }
        String hashedPassword = passwordEncoder.encode(rawPassword);
        User user = User.of(email, hashedPassword, role, username);
        user.setPhone(phone);
        return userRepository.save(user);
    }

    @Transactional(readOnly = true)
    public User login(String identifier, String rawPassword) {
        User user = userRepository.findByUsername(identifier);
        if (user == null) {
            user = userRepository.findByEmail(identifier);
        }

        if (user == null || !passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw new BadCredentialsException("Invalid credentials");
        }

        return user;
    }

    public User getCurrentUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AuthenticatedUserPrincipal principal)) {
            return null;
        }
        return userRepository.findById(principal.userId()).orElse(null);
    }
}