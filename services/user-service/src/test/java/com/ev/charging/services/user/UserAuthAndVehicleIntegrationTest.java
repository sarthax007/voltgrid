package com.ev.charging.services.user;

import com.ev.charging.services.model.User;
import com.ev.charging.services.repository.UserRepository;
import com.ev.charging.services.user.dto.AuthResponse;
import com.ev.charging.services.user.dto.GoogleAuthRequest;
import com.ev.charging.services.user.dto.LoginRequest;
import com.ev.charging.services.user.dto.RefreshTokenRequest;
import com.ev.charging.services.user.dto.RegisterRequest;
import com.ev.charging.services.user.dto.VehicleDto;
import com.ev.charging.services.user.dto.VehicleRequest;
import com.ev.charging.services.user.security.JwtTokenService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "user.auth.access-token-ttl-seconds=900",
        "user.auth.refresh-token-ttl-seconds=604800"
})
class UserAuthAndVehicleIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtTokenService jwtTokenService;

    @BeforeEach
    void configureRestClient() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void registerLoginRefreshAndRejectBadOrExpiredCredentials() {
        RegisterRequest registerReq = new RegisterRequest(
                "alice.driver@voltgrid.in",
                "alice_driver",
                "StrongPass123!",
                "+919900112233",
                User.Role.DRIVER);

        ResponseEntity<String> rawRegister = restTemplate.postForEntity(
                "/v1/auth/register", registerReq, String.class);
        assertThat(rawRegister.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(rawRegister.getBody()).doesNotContain("StrongPass123!");
        assertThat(rawRegister.getBody()).doesNotContain("passwordHash");

        User persisted = userRepository.findByEmail("alice.driver@voltgrid.in");
        assertThat(persisted).isNotNull();
        assertThat(persisted.getPasswordHash()).startsWith("$2");
        assertThat(persisted.getPasswordHash()).isNotEqualTo("StrongPass123!");

        ResponseEntity<AuthResponse> loginResp = restTemplate.postForEntity(
                "/v1/auth/login",
                new LoginRequest("alice.driver@voltgrid.in", "StrongPass123!"),
                AuthResponse.class);
        assertThat(loginResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        AuthResponse auth = loginResp.getBody();
        assertThat(auth).isNotNull();
        assertThat(auth.accessToken()).isNotBlank();
        assertThat(auth.refreshToken()).isNotBlank();
        assertThat(auth.expiresInSeconds()).isEqualTo(900L);

        ResponseEntity<String> badLogin = restTemplate.postForEntity(
                "/v1/auth/login",
                new LoginRequest("alice.driver@voltgrid.in", "WrongPassword!"),
                String.class);
        assertThat(badLogin.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(badLogin.getBody()).contains("UNAUTHORIZED");

        ResponseEntity<String> meOk = restTemplate.exchange(
                "/v1/auth/me",
                HttpMethod.GET,
                new HttpEntity<>(bearer(auth.accessToken())),
                String.class);
        assertThat(meOk.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(meOk.getBody()).contains("alice_driver").doesNotContain("passwordHash");

        ResponseEntity<AuthResponse> refreshResp = restTemplate.postForEntity(
                "/v1/auth/refresh",
                new RefreshTokenRequest(auth.refreshToken()),
                AuthResponse.class);
        assertThat(refreshResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(refreshResp.getBody()).isNotNull();
        assertThat(refreshResp.getBody().accessToken()).isNotBlank();

        String expiredToken = jwtTokenService.generateToken(
                persisted, JwtTokenService.TOKEN_TYPE_ACCESS, -10);
        ResponseEntity<String> expiredResp = restTemplate.exchange(
                "/v1/auth/me",
                HttpMethod.GET,
                new HttpEntity<>(bearer(expiredToken)),
                String.class);
        assertThat(expiredResp.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(expiredResp.getBody()).contains("expired");
    }

    @Test
    void roleChecksBlockDriversFromOperatorAndAdminEndpoints() {
        String driverToken = registerAndGetToken("bob.driver@voltgrid.in", "bob_driver", User.Role.DRIVER);
        String operatorToken = registerAndGetToken("op.zone@voltgrid.in", "op_zone", User.Role.OPERATOR);

        User admin = User.of(
                "admin@voltgrid.in",
                passwordEncoder.encode("AdminPass123!"),
                User.Role.ADMIN,
                "platform_admin");
        userRepository.save(admin);
        AuthResponse adminAuth = restTemplate.postForObject(
                "/v1/auth/login",
                new LoginRequest("admin@voltgrid.in", "AdminPass123!"),
                AuthResponse.class);
        assertThat(adminAuth).isNotNull();

        ResponseEntity<String> driverOnOperator = restTemplate.exchange(
                "/v1/operator/dashboard",
                HttpMethod.GET,
                new HttpEntity<>(bearer(driverToken)),
                String.class);
        assertThat(driverOnOperator.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> driverOnAdmin = restTemplate.exchange(
                "/v1/admin/users",
                HttpMethod.GET,
                new HttpEntity<>(bearer(driverToken)),
                String.class);
        assertThat(driverOnAdmin.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> operatorOnOperator = restTemplate.exchange(
                "/v1/operator/dashboard",
                HttpMethod.GET,
                new HttpEntity<>(bearer(operatorToken)),
                String.class);
        assertThat(operatorOnOperator.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(operatorOnOperator.getBody()).contains("OPERATOR_ACCESS_GRANTED");

        ResponseEntity<String> operatorOnAdmin = restTemplate.exchange(
                "/v1/admin/users",
                HttpMethod.GET,
                new HttpEntity<>(bearer(operatorToken)),
                String.class);
        assertThat(operatorOnAdmin.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> adminOnAdmin = restTemplate.exchange(
                "/v1/admin/users",
                HttpMethod.GET,
                new HttpEntity<>(bearer(adminAuth.accessToken())),
                String.class);
        assertThat(adminOnAdmin.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(adminOnAdmin.getBody()).doesNotContain("passwordHash");

        ResponseEntity<String> selfAdminReg = restTemplate.postForEntity(
                "/v1/auth/register",
                new RegisterRequest("rogue@voltgrid.in", "rogue_admin", "StrongPass123!", null, User.Role.ADMIN),
                String.class);
        assertThat(selfAdminReg.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void driverManagesOnlyOwnVehiclesAndInvalidConnectorIsRejected() {
        String driverAToken = registerAndGetToken("d1@voltgrid.in", "driver_one", User.Role.DRIVER);
        String driverBToken = registerAndGetToken("d2@voltgrid.in", "driver_two", User.Role.DRIVER);

        ResponseEntity<String> invalidConnector = restTemplate.exchange(
                "/v1/vehicles",
                HttpMethod.POST,
                new HttpEntity<>(
                        new VehicleRequest("Tata", "Curvv", "MH12XX0001", "NO_SUCH_PLUG", new BigDecimal("55.0")),
                        bearer(driverAToken)),
                String.class);
        assertThat(invalidConnector.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidConnector.getBody()).contains("Invalid connectorType");

        ResponseEntity<VehicleDto> createdResp = restTemplate.exchange(
                "/v1/vehicles",
                HttpMethod.POST,
                new HttpEntity<>(
                        new VehicleRequest("Tata", "Nexon EV", "MH12EV1111", "CCS2", new BigDecimal("40.50")),
                        bearer(driverAToken)),
                VehicleDto.class);
        assertThat(createdResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        VehicleDto created = createdResp.getBody();
        assertThat(created).isNotNull();
        Long vehicleId = created.id();

        ResponseEntity<VehicleDto> updatedResp = restTemplate.exchange(
                "/v1/vehicles/" + vehicleId,
                HttpMethod.PUT,
                new HttpEntity<>(
                        new VehicleRequest("Tata", "Nexon EV Max", "MH12EV1111", "CCS2", new BigDecimal("45.00")),
                        bearer(driverAToken)),
                VehicleDto.class);
        assertThat(updatedResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(updatedResp.getBody()).isNotNull();
        assertThat(updatedResp.getBody().model()).isEqualTo("Nexon EV Max");

        ResponseEntity<String> otherGet = restTemplate.exchange(
                "/v1/vehicles/" + vehicleId,
                HttpMethod.GET,
                new HttpEntity<>(bearer(driverBToken)),
                String.class);
        assertThat(otherGet.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> otherPut = restTemplate.exchange(
                "/v1/vehicles/" + vehicleId,
                HttpMethod.PUT,
                new HttpEntity<>(
                        new VehicleRequest("MG", "ZS EV", "MH12EV2222", "CCS2", new BigDecimal("50.00")),
                        bearer(driverBToken)),
                String.class);
        assertThat(otherPut.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> otherDelete = restTemplate.exchange(
                "/v1/vehicles/" + vehicleId,
                HttpMethod.DELETE,
                new HttpEntity<>(bearer(driverBToken)),
                String.class);
        assertThat(otherDelete.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Void> ownerDelete = restTemplate.exchange(
                "/v1/vehicles/" + vehicleId,
                HttpMethod.DELETE,
                new HttpEntity<>(bearer(driverAToken)),
                Void.class);
        assertThat(ownerDelete.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void googleAuthRequiresValidInternalTokenAndAutoProvisionsOrSignsInExistingUser() {
        GoogleAuthRequest googleReq = new GoogleAuthRequest(
                "google.ev.driver@voltgrid.io",
                "Priya Deshmukh",
                "google-sub-999",
                User.Role.DRIVER);

        ResponseEntity<String> missingInternal = restTemplate.postForEntity(
                "/v1/auth/google", googleReq, String.class);
        assertThat(missingInternal.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String internalSecret = "voltgrid-test-internal-secret-at-least-32";
        String validInternalToken = Jwts.builder()
                .id(UUID.randomUUID().toString())
                .issuer("voltgrid-bff")
                .subject("anonymous")
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(120)))
                .signWith(Keys.hmacShaKeyFor(internalSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Internal-Token", validInternalToken);

        ResponseEntity<AuthResponse> firstSignIn = restTemplate.exchange(
                "/v1/auth/google",
                HttpMethod.POST,
                new HttpEntity<>(googleReq, headers),
                AuthResponse.class);
        assertThat(firstSignIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(firstSignIn.getBody()).isNotNull();
        assertThat(firstSignIn.getBody().accessToken()).isNotBlank();
        assertThat(firstSignIn.getBody().user().email()).isEqualTo("google.ev.driver@voltgrid.io");
        Long provisionedId = firstSignIn.getBody().user().id();

        ResponseEntity<AuthResponse> secondSignIn = restTemplate.exchange(
                "/v1/auth/google",
                HttpMethod.POST,
                new HttpEntity<>(googleReq, headers),
                AuthResponse.class);
        assertThat(secondSignIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(secondSignIn.getBody()).isNotNull();
        assertThat(secondSignIn.getBody().user().id()).isEqualTo(provisionedId);
    }

    private String registerAndGetToken(String email, String username, User.Role role) {
        ResponseEntity<AuthResponse> resp = restTemplate.postForEntity(
                "/v1/auth/register",
                new RegisterRequest(email, username, "StrongPass123!", null, role),
                AuthResponse.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(resp.getBody()).isNotNull();
        return resp.getBody().accessToken();
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }
}
