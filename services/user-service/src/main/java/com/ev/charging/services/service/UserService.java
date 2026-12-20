package com.ev.charging.services.service;

import com.ev.charging.services.model.User;
import com.ev.charging.services.model.User.Role;
import com.ev.charging.services.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public User register(String email, String rawPassword, Role role, String username) {
        String hashedPassword = passwordEncoder.encode(rawPassword);
        User user = User.of(email, hashedPassword, role, username);
        return userRepository.save(user);
    }

    @Transactional
    public User login(String identifier, String rawPassword) {
        User user = userRepository.findByUsername(identifier);
        if (user == null) {
            user = userRepository.findByEmail(identifier);
        }

        if (user == null || !passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Invalid credentials");
        }

        return user;
    }

    public User getCurrentUser() {
        // In a real app, this would come from the JWT context
        return null;
    }
}