package com.ev.charging.services.user.security;

import com.ev.charging.services.model.User;
import com.ev.charging.shared.config.VoltgridProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtTokenServiceTest {

    private JwtTokenService jwtTokenService;
    private User driver;

    @BeforeEach
    void setUp() {
        VoltgridProperties props = new VoltgridProperties();
        props.setEnv("test");
        props.getSecurity().setJwtSecret("voltgrid-unit-test-jwt-secret-key-min-32-chars");
        props.getSecurity().setInternalTokenSecret("voltgrid-unit-test-internal-secret-min-32-chars");
        props.getRedis().setHost("localhost");
        props.getRedis().setPort(6379);
        props.getKafka().setBootstrapServers("localhost:9092");

        jwtTokenService = new JwtTokenService(props, 900, 604800);
        driver = User.of("driver@voltgrid.in", "$2a$10$hash", User.Role.DRIVER, "driver1");
        driver.setId(42L);
    }

    @Test
    void issuesAndParsesSignedAccessAndRefreshTokens() {
        String access = jwtTokenService.generateAccessToken(driver);
        String refresh = jwtTokenService.generateRefreshToken(driver);

        AuthenticatedUserPrincipal principal = jwtTokenService.parseAccessToken(access);
        assertThat(principal.userId()).isEqualTo(42L);
        assertThat(principal.email()).isEqualTo("driver@voltgrid.in");
        assertThat(principal.role()).isEqualTo(User.Role.DRIVER);
        assertThat(jwtTokenService.parseRefreshTokenUserId(refresh)).isEqualTo(42L);
    }

    @Test
    void rejectsExpiredAndWrongTypeTokens() {
        String expired = jwtTokenService.generateToken(driver, JwtTokenService.TOKEN_TYPE_ACCESS, -5);
        assertThatThrownBy(() -> jwtTokenService.parseAccessToken(expired))
                .isInstanceOf(JwtAuthenticationException.class)
                .hasMessageContaining("expired");

        String refresh = jwtTokenService.generateRefreshToken(driver);
        assertThatThrownBy(() -> jwtTokenService.parseAccessToken(refresh))
                .isInstanceOf(JwtAuthenticationException.class);
    }
}
