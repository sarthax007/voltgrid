package com.ev.charging.services.model;

import com.ev.charging.shared.model.ErrorBody;
import jakarta.persistence.*;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;
import java.util.UUID;

@Entity
@Table(name = "users")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;

    @Column(unique = true, nullable = false)
    private String email;

    @Column(nullable = false)
    private String passwordHash; // Never returned in responses

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Role role;

    @Column(unique = true, nullable = false)
    private String username;

    // Getter for role that excludes password
    public Role getRole() {
        return role;
    }

    // Builder-style factory to create user without password
    public static User of(String email, String passwordHash, Role role, String username) {
        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordHash);
        user.setRole(role);
        user.setUsername(username);
        return user;
    }

    public enum Role {
        DRIVER,
        OPERATOR,
        ADMIN
    }
}