package com.ev.charging.bff;

import com.ev.charging.bff.dto.BffViews.BffAuthSessionResponse;
import com.ev.charging.bff.dto.BffViews.DirectionsResponse;
import com.ev.charging.bff.dto.BffViews.DriverDashboardResponse;
import com.ev.charging.bff.dto.BffViews.DriverHistoryResponse;
import com.ev.charging.bff.dto.BffViews.ExploreStationsResponse;
import com.ev.charging.bff.dto.BffViews.OperatorDashboardResponse;
import com.ev.charging.bff.dto.BffViews.StationDetailsResponse;
import com.ev.charging.shared.config.VoltgridProperties;
import com.ev.charging.shared.model.ErrorBody;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import javax.crypto.SecretKey;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "bff.clients.connect-timeout-ms=500",
        "bff.clients.read-timeout-ms=600",
        "bff.clients.aggregation-timeout-ms=700",
        "bff.auth.google-client-id=voltgrid-test-google-client.apps.googleusercontent.com"
})
class BffAggregationAndSecurityIntegrationTest {

    private static final String JWT_SECRET = "voltgrid-test-jwt-secret-key-at-least-32-chars";
    private static final String GOOGLE_CLIENT_ID = "voltgrid-test-google-client.apps.googleusercontent.com";
    private static final KeyPair GOOGLE_RSA_KEY_PAIR;
    private static final HttpServer DOWNSTREAM_STUB;
    private static final AtomicBoolean FAIL_STATION_SEARCH = new AtomicBoolean(false);
    private static final AtomicBoolean DEGRADE_AVAILABILITY = new AtomicBoolean(false);
    private static final AtomicBoolean DEGRADE_PRICING = new AtomicBoolean(false);
    private static final AtomicBoolean DEGRADE_NOTIFICATIONS = new AtomicBoolean(false);
    private static final AtomicBoolean CONFLICT_ON_BOOKING = new AtomicBoolean(false);
    private static final java.util.concurrent.atomic.AtomicInteger OSRM_FALLBACK_HITS =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final Map<String, String> CAPTURED_HEADERS = new ConcurrentHashMap<>();

    static {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            GOOGLE_RSA_KEY_PAIR = kpg.generateKeyPair();
            DOWNSTREAM_STUB = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            DOWNSTREAM_STUB.setExecutor(Executors.newCachedThreadPool());
            DOWNSTREAM_STUB.createContext("/", BffAggregationAndSecurityIntegrationTest::handleStubRequest);
            DOWNSTREAM_STUB.start();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to start downstream HTTP stub", ex);
        }
    }

    @DynamicPropertySource
    static void stubUrls(DynamicPropertyRegistry registry) {
        String baseUrl = "http://127.0.0.1:" + DOWNSTREAM_STUB.getAddress().getPort();
        registry.add("bff.clients.user-base-url", () -> baseUrl);
        registry.add("bff.auth.google-jwks-uri", () -> baseUrl + "/oauth2/v3/certs");
        registry.add("bff.clients.station-base-url", () -> baseUrl);
        registry.add("bff.clients.availability-base-url", () -> baseUrl);
        registry.add("bff.clients.pricing-base-url", () -> baseUrl);
        registry.add("bff.clients.reservation-base-url", () -> baseUrl);
        registry.add("bff.clients.session-base-url", () -> baseUrl);
        registry.add("bff.clients.billing-base-url", () -> baseUrl);
        registry.add("bff.clients.notification-base-url", () -> baseUrl);
        registry.add("bff.clients.operator-adapter-base-url", () -> baseUrl);
        registry.add("bff.clients.settlement-base-url", () -> baseUrl);
        registry.add("bff.routing.primary-osrm-base-url", () -> baseUrl + "/osrm-down");
        registry.add("bff.routing.fallback-osrm-base-url", () -> baseUrl);
    }

    @AfterAll
    static void stopStub() {
        DOWNSTREAM_STUB.stop(0);
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private VoltgridProperties voltgridProperties;

    @BeforeEach
    void resetFlags() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        FAIL_STATION_SEARCH.set(false);
        DEGRADE_AVAILABILITY.set(false);
        DEGRADE_PRICING.set(false);
        DEGRADE_NOTIFICATIONS.set(false);
        CONFLICT_ON_BOOKING.set(false);
        OSRM_FALLBACK_HITS.set(0);
        CAPTURED_HEADERS.clear();
    }

    @Test
    void enforcesAuthCookieSessionsRolesAndCors() {
        // Unauthenticated requests to protected routes return 401 ErrorBody
        ResponseEntity<ErrorBody> unauthDash = restTemplate.getForEntity(
                "/api/v1/bff/driver/dashboard", ErrorBody.class);
        assertThat(unauthDash.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unauthDash.getBody()).isNotNull();
        assertThat(unauthDash.getBody().getTraceId()).isNotBlank();

        ResponseEntity<ErrorBody> unauthBook = restTemplate.postForEntity(
                "/api/v1/bff/bookings", Map.of("chargerId", 10), ErrorBody.class);
        assertThat(unauthBook.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Login via BFF sets HttpOnly cookies and omits raw tokens from response body
        ResponseEntity<BffAuthSessionResponse> loginResp = restTemplate.postForEntity(
                "/api/v1/bff/auth/login",
                Map.of("email", "driver@voltgrid.io", "password", "secret"),
                BffAuthSessionResponse.class);
        assertThat(loginResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(loginResp.getBody()).isNotNull();
        assertThat(loginResp.getBody().authenticated()).isTrue();
        assertThat(loginResp.getBody().cookieSession()).isTrue();

        List<String> setCookies = loginResp.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(setCookies).isNotNull();
        assertThat(setCookies).anySatisfy(c -> assertThat(c).contains("voltgrid_access=").contains("HttpOnly"));

        String accessCookie = setCookies.stream()
                .filter(c -> c.startsWith("voltgrid_access="))
                .findFirst()
                .orElseThrow()
                .split(";")[0];

        // Cookie-authenticated call to /auth/me propagates Authorization + X-Internal-Token + X-Trace-Id
        HttpHeaders cookieHeaders = new HttpHeaders();
        cookieHeaders.add(HttpHeaders.COOKIE, accessCookie);
        cookieHeaders.add("X-Trace-Id", "trace-cookie-1");
        ResponseEntity<String> meResp = restTemplate.exchange(
                "/api/v1/bff/auth/me", HttpMethod.GET, new HttpEntity<>(cookieHeaders), String.class);
        assertThat(meResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(meResp.getHeaders().getFirst("X-Trace-Id")).isEqualTo("trace-cookie-1");
        assertThat(CAPTURED_HEADERS.get("me:Authorization")).startsWith("Bearer ");
        assertThat(CAPTURED_HEADERS.get("me:X-Internal-Token")).isNotBlank();
        assertThat(CAPTURED_HEADERS.get("me:X-Trace-Id")).isEqualTo("trace-cookie-1");

        // DRIVER calling OPERATOR dashboard receives 403 Forbidden
        ResponseEntity<ErrorBody> forbiddenResp = restTemplate.exchange(
                "/api/v1/bff/operator/dashboard?operatorId=7",
                HttpMethod.GET,
                new HttpEntity<>(cookieHeaders),
                ErrorBody.class);
        assertThat(forbiddenResp.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // CORS preflight for React/Vite frontend
        HttpHeaders corsHeaders = new HttpHeaders();
        corsHeaders.add(HttpHeaders.ORIGIN, "http://localhost:5173");
        corsHeaders.add(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET");
        ResponseEntity<String> corsResp = restTemplate.exchange(
                "/api/v1/bff/stations/explore?lat=12.97&lng=77.59",
                HttpMethod.OPTIONS,
                new HttpEntity<>(corsHeaders),
                String.class);
        assertThat(corsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(corsResp.getHeaders().getAccessControlAllowOrigin()).isEqualTo("http://localhost:5173");

        // Google OAuth verifies RSA ID token against JWKS, provisions via user-service, and sets HttpOnly cookies
        String validGoogleJwt = mintGoogleIdToken(GOOGLE_CLIENT_ID, "https://accounts.google.com", true);
        ResponseEntity<BffAuthSessionResponse> googleResp = restTemplate.postForEntity(
                "/api/v1/bff/auth/google",
                Map.of("idToken", validGoogleJwt),
                BffAuthSessionResponse.class);
        assertThat(googleResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(googleResp.getBody()).isNotNull();
        assertThat(googleResp.getBody().authenticated()).isTrue();
        assertThat(googleResp.getBody().user().email()).isEqualTo("google.driver@voltgrid.io");
        assertThat(CAPTURED_HEADERS.get("google:X-Internal-Token")).isNotBlank();
        List<String> googleCookies = googleResp.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertThat(googleCookies).isNotNull();
        assertThat(googleCookies).anySatisfy(c -> assertThat(c).contains("voltgrid_access=").contains("HttpOnly"));

        // Mismatched audience rejects Google login cleanly with 401
        String wrongAudJwt = mintGoogleIdToken("other-client.apps.googleusercontent.com",
                "https://accounts.google.com", true);
        ResponseEntity<ErrorBody> badGoogleResp = restTemplate.postForEntity(
                "/api/v1/bff/auth/google",
                Map.of("idToken", wrongAudJwt),
                ErrorBody.class);
        assertThat(badGoogleResp.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // Public /directions falls back from primary OSRM to secondary OSRM and caches in Caffeine
        ResponseEntity<DirectionsResponse> dirFirst = restTemplate.getForEntity(
                "/api/v1/bff/directions?originLat=18.5204&originLng=73.8567&destLat=18.4738&destLng=73.8689",
                DirectionsResponse.class);
        assertThat(dirFirst.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(dirFirst.getBody()).isNotNull();
        assertThat(dirFirst.getBody().provider()).isEqualTo("OSM_DE");
        assertThat(dirFirst.getBody().coordinates()).hasSize(2);
        assertThat(dirFirst.getBody().steps()).hasSize(2);
        assertThat(OSRM_FALLBACK_HITS.get()).isEqualTo(1);

        ResponseEntity<DirectionsResponse> dirCached = restTemplate.getForEntity(
                "/api/v1/bff/directions?originLat=18.5204&originLng=73.8567&destLat=18.4738&destLng=73.8689",
                DirectionsResponse.class);
        assertThat(dirCached.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(OSRM_FALLBACK_HITS.get()).isEqualTo(1);
    }

    @Test
    void exploresStationsWithParallelEnrichmentAndPartialDegradationFallbacks() {
        ResponseEntity<ExploreStationsResponse> healthy = restTemplate.getForEntity(
                "/api/v1/bff/stations/explore?lat=12.97&lng=77.59",
                ExploreStationsResponse.class);
        assertThat(healthy.getStatusCode()).isEqualTo(HttpStatus.OK);
        ExploreStationsResponse body = healthy.getBody();
        assertThat(body).isNotNull();
        assertThat(body.degradedServices()).isEmpty();
        assertThat(body.items()).hasSize(1);
        assertThat(body.items().get(0).liveAvailabilityStatus()).isEqualTo("AVAILABLE");
        assertThat(body.items().get(0).freeSlots()).isEqualTo(3);
        assertThat(body.items().get(0).quotedPricePerKwh()).isEqualByComparingTo("19.50");

        // Availability + Pricing degrade simultaneously -> station list still succeeds with UNKNOWN + fallback rate
        DEGRADE_AVAILABILITY.set(true);
        DEGRADE_PRICING.set(true);
        ResponseEntity<ExploreStationsResponse> degraded = restTemplate.getForEntity(
                "/api/v1/bff/stations/explore?lat=12.97&lng=77.59",
                ExploreStationsResponse.class);
        assertThat(degraded.getStatusCode()).isEqualTo(HttpStatus.OK);
        ExploreStationsResponse degBody = degraded.getBody();
        assertThat(degBody).isNotNull();
        assertThat(degBody.degradedServices()).contains("availability", "pricing");
        assertThat(degBody.items()).hasSize(1);
        assertThat(degBody.items().get(0).liveAvailabilityStatus()).isEqualTo("UNKNOWN");
        assertThat(degBody.items().get(0).staleAvailability()).isTrue();
        assertThat(degBody.items().get(0).quotedPricePerKwh()).isEqualByComparingTo("16.00");

        // Station details joins chargers, availability, and tariff breakdown
        DEGRADE_AVAILABILITY.set(false);
        DEGRADE_PRICING.set(false);
        ResponseEntity<StationDetailsResponse> detailsResp = restTemplate.getForEntity(
                "/api/v1/bff/stations/10/details", StationDetailsResponse.class);
        assertThat(detailsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        StationDetailsResponse details = detailsResp.getBody();
        assertThat(details).isNotNull();
        assertThat(details.chargers()).hasSize(1);
        assertThat(details.chargers().get(0).liveAvailabilityStatus()).isEqualTo("CHARGING");
        assertThat(details.tariffBreakdown().quotedPricePerKwh()).isEqualByComparingTo("19.50");

        // Critical station-service outage returns sanitized 503 ErrorBody (no internal service names leaked)
        FAIL_STATION_SEARCH.set(true);
        ResponseEntity<ErrorBody> stationDown = restTemplate.getForEntity(
                "/api/v1/bff/stations/explore?lat=12.97&lng=77.59", ErrorBody.class);
        assertThat(stationDown.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(stationDown.getBody()).isNotNull();
        assertThat(stationDown.getBody().getTraceId()).isNotBlank();
        assertThat(stationDown.getBody().getMessage()).doesNotContain("station-service").doesNotContain("127.0.0.1");
    }

    @Test
    void aggregatesDriverAndOperatorDashboardsAndPropagatesMutatingHeaders() {
        String driverJwt = mintToken("42", "DRIVER");
        HttpHeaders driverHeaders = new HttpHeaders();
        driverHeaders.setBearerAuth(driverJwt);
        driverHeaders.setContentType(MediaType.APPLICATION_JSON);
        driverHeaders.set("X-Trace-Id", "trace-drv-9");

        // Driver dashboard aggregates reservations, active session telemetry, invoices, and unread notifications
        ResponseEntity<DriverDashboardResponse> dashResp = restTemplate.exchange(
                "/api/v1/bff/driver/dashboard",
                HttpMethod.GET,
                new HttpEntity<>(driverHeaders),
                DriverDashboardResponse.class);
        assertThat(dashResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        DriverDashboardResponse dash = dashResp.getBody();
        assertThat(dash).isNotNull();
        assertThat(dash.userId()).isEqualTo("42");
        assertThat(dash.activeOrUpcomingReservations()).hasSize(1);
        assertThat(dash.activeSession()).isNotNull();
        assertThat(dash.activeSessionTelemetry()).isNotNull();
        assertThat(dash.activeSessionTelemetry().socPercent()).isEqualTo(68);
        assertThat(dash.recentInvoices()).hasSize(1);
        assertThat(dash.unreadNotificationCount()).isEqualTo(2);

        // Partial degradation in notification-service still renders driver dashboard cleanly
        DEGRADE_NOTIFICATIONS.set(true);
        ResponseEntity<DriverDashboardResponse> degradedDash = restTemplate.exchange(
                "/api/v1/bff/driver/dashboard",
                HttpMethod.GET,
                new HttpEntity<>(driverHeaders),
                DriverDashboardResponse.class);
        assertThat(degradedDash.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(degradedDash.getBody().degradedServices()).contains("notification");
        assertThat(degradedDash.getBody().activeOrUpcomingReservations()).hasSize(1);

        // Pass-through booking requires Idempotency-Key
        ResponseEntity<ErrorBody> missingIdem = restTemplate.exchange(
                "/api/v1/bff/bookings",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("chargerId", 101), driverHeaders),
                ErrorBody.class);
        assertThat(missingIdem.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // Valid booking + session start + session stop forward Authorization, Idempotency-Key, and X-Trace-Id
        driverHeaders.set("Idempotency-Key", "bff-book-123");
        ResponseEntity<String> bookResp = restTemplate.exchange(
                "/api/v1/bff/bookings",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("chargerId", 101), driverHeaders),
                String.class);
        assertThat(bookResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(CAPTURED_HEADERS.get("book:Authorization")).isEqualTo("Bearer " + driverJwt);
        assertThat(CAPTURED_HEADERS.get("book:Idempotency-Key")).isEqualTo("bff-book-123");
        assertThat(CAPTURED_HEADERS.get("book:X-Trace-Id")).isEqualTo("trace-drv-9");

        // Conflict on booking propagates clean 409 ErrorBody
        CONFLICT_ON_BOOKING.set(true);
        ResponseEntity<ErrorBody> conflictResp = restTemplate.exchange(
                "/api/v1/bff/bookings",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("chargerId", 101), driverHeaders),
                ErrorBody.class);
        assertThat(conflictResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflictResp.getBody().getCode()).isEqualTo("SLOT_CONFLICT");

        ResponseEntity<String> startResp = restTemplate.exchange(
                "/api/v1/bff/sessions/start",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("chargerId", 101, "idTag", "TAG-42"), driverHeaders),
                String.class);
        assertThat(startResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(CAPTURED_HEADERS.get("start:Idempotency-Key")).isEqualTo("bff-book-123");

        ResponseEntity<String> stopResp = restTemplate.exchange(
                "/api/v1/bff/sessions/900/stop",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reason", "Driver finished"), driverHeaders),
                String.class);
        assertThat(stopResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(CAPTURED_HEADERS.get("stop:Idempotency-Key")).isEqualTo("bff-book-123");

        // Cancel booking, driver history, invoice PDF ownership check, and notification proxies
        ResponseEntity<String> cancelResp = restTemplate.exchange(
                "/api/v1/bff/bookings/301/cancel",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("reason", "Schedule change"), driverHeaders),
                String.class);
        assertThat(cancelResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(cancelResp.getBody()).contains("CANCELLED");

        ResponseEntity<DriverHistoryResponse> historyResp = restTemplate.exchange(
                "/api/v1/bff/driver/history",
                HttpMethod.GET,
                new HttpEntity<>(driverHeaders),
                DriverHistoryResponse.class);
        assertThat(historyResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(historyResp.getBody()).isNotNull();
        assertThat(historyResp.getBody().sessions()).hasSize(1);
        assertThat(historyResp.getBody().invoices()).hasSize(1);

        ResponseEntity<byte[]> pdfResp = restTemplate.exchange(
                "/api/v1/bff/invoices/899/pdf",
                HttpMethod.GET,
                new HttpEntity<>(driverHeaders),
                byte[].class);
        assertThat(pdfResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new String(pdfResp.getBody(), StandardCharsets.UTF_8)).startsWith("%PDF-1.4");

        // Different driver cannot download someone else's invoice PDF
        ResponseEntity<ErrorBody> foreignPdf = restTemplate.exchange(
                "/api/v1/bff/invoices/999/pdf",
                HttpMethod.GET,
                new HttpEntity<>(driverHeaders),
                ErrorBody.class);
        assertThat(foreignPdf.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> readNotif = restTemplate.exchange(
                "/api/v1/bff/notifications/1/read",
                HttpMethod.POST,
                new HttpEntity<>(driverHeaders),
                String.class);
        assertThat(readNotif.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readNotif.getBody()).contains("Reservation Confirmed");

        // Operator dashboard aggregates stations, circuit health, sessions, and settlements
        String opJwt = mintToken("7", "OPERATOR");
        HttpHeaders opHeaders = new HttpHeaders();
        opHeaders.setBearerAuth(opJwt);
        ResponseEntity<OperatorDashboardResponse> opDashResp = restTemplate.exchange(
                "/api/v1/bff/operator/dashboard?operatorId=7",
                HttpMethod.GET,
                new HttpEntity<>(opHeaders),
                OperatorDashboardResponse.class);
        assertThat(opDashResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        OperatorDashboardResponse opDash = opDashResp.getBody();
        assertThat(opDash).isNotNull();
        assertThat(opDash.operatorCode()).isEqualTo("TATA-PWR");
        assertThat(opDash.stations()).hasSize(1);
        assertThat(opDash.chargerCircuitHealth()).hasSize(1);
        assertThat(opDash.settlementSummary().totalPaidAmount()).isEqualByComparingTo("4200.00");
        assertThat(opDash.settlementSummary().payoutCount()).isEqualTo(1);
    }

    private String mintToken(String userId, String role) {
        assertThat(voltgridProperties.getSecurity().getJwtSecret()).isEqualTo(JWT_SECRET);
        SecretKey key = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(userId)
                .claim("email", "user" + userId + "@voltgrid.io")
                .claim("username", "user" + userId)
                .claim("role", role)
                .claim("token_type", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(600)))
                .signWith(key)
                .compact();
    }

    private static String mintGoogleIdToken(String audience, String issuer, boolean emailVerified) {
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId("test-google-key-1").and()
                .issuer(issuer)
                .subject("google-sub-42")
                .claim("aud", audience)
                .claim("email", "google.driver@voltgrid.io")
                .claim("email_verified", emailVerified)
                .claim("name", "Google Driver")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(GOOGLE_RSA_KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private static void handleStubRequest(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        Headers reqHeaders = ex.getRequestHeaders();

        if (path.startsWith("/osrm-down/")) {
            writeJson(ex, 503, "{\"code\":\"OSRM_DOWN\"}");
            return;
        }
        if (path.startsWith("/route/v1/driving/")) {
            OSRM_FALLBACK_HITS.incrementAndGet();
            writeJson(ex, 200, "{\"code\":\"Ok\",\"routes\":[{\"distance\":5420.0,\"duration\":660.0,"
                    + "\"geometry\":{\"type\":\"LineString\",\"coordinates\":"
                    + "[[73.8567,18.5204],[73.8689,18.4738]]},"
                    + "\"legs\":[{\"steps\":[{\"distance\":1200,\"duration\":120,\"name\":\"Satara Rd\","
                    + "\"maneuver\":{\"type\":\"depart\"}},"
                    + "{\"distance\":4220,\"duration\":540,\"name\":\"Bibwewadi Rd\","
                    + "\"maneuver\":{\"type\":\"turn\",\"modifier\":\"left\"}}]}]}]}");
            return;
        }
        if ("/oauth2/v3/certs".equals(path)) {
            RSAPublicKey pub = (RSAPublicKey) GOOGLE_RSA_KEY_PAIR.getPublic();
            String n = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(pub.getModulus().toByteArray());
            String e = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(pub.getPublicExponent().toByteArray());
            writeJson(ex, 200, "{\"keys\":[{\"kty\":\"RSA\",\"alg\":\"RS256\",\"use\":\"sig\","
                    + "\"kid\":\"test-google-key-1\",\"n\":\"" + n + "\",\"e\":\"" + e + "\"}]}");
            return;
        }
        if ("/v1/auth/google".equals(path)) {
            capture(reqHeaders, "google");
            SecretKey key = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
            Instant now = Instant.now();
            String token = Jwts.builder()
                    .subject("42")
                    .claim("role", "DRIVER")
                    .claim("token_type", "access")
                    .issuedAt(Date.from(now))
                    .expiration(Date.from(now.plusSeconds(900)))
                    .signWith(key)
                    .compact();
            writeJson(ex, 200, "{\"accessToken\":\"" + token + "\",\"refreshToken\":\"ref-google-1\","
                    + "\"tokenType\":\"Bearer\",\"expiresInSeconds\":900,"
                    + "\"user\":{\"id\":42,\"email\":\"google.driver@voltgrid.io\",\"username\":\"google_driver\","
                    + "\"fullName\":\"Google Driver\",\"role\":\"DRIVER\"}}");
            return;
        }
        if ("/v1/auth/login".equals(path)) {
            SecretKey key = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
            Instant now = Instant.now();
            String token = Jwts.builder()
                    .subject("42")
                    .claim("role", "DRIVER")
                    .claim("token_type", "access")
                    .issuedAt(Date.from(now))
                    .expiration(Date.from(now.plusSeconds(900)))
                    .signWith(key)
                    .compact();
            writeJson(ex, 200, "{\"accessToken\":\"" + token + "\",\"refreshToken\":\"ref-1\","
                    + "\"tokenType\":\"Bearer\",\"expiresInSeconds\":900,"
                    + "\"user\":{\"id\":42,\"email\":\"driver@voltgrid.io\",\"username\":\"driver42\","
                    + "\"fullName\":\"Driver 42\",\"role\":\"DRIVER\"}}");
            return;
        }
        if ("/v1/auth/me".equals(path)) {
            capture(reqHeaders, "me");
            writeJson(ex, 200, "{\"id\":42,\"email\":\"driver@voltgrid.io\","
                    + "\"username\":\"driver42\",\"role\":\"DRIVER\"}");
            return;
        }
        if ("/v1/stations/search".equals(path)) {
            if (FAIL_STATION_SEARCH.get()) {
                writeJson(ex, 503, "{\"code\":\"STATION_DOWN\",\"message\":\"Station catalog unavailable\"}");
                return;
            }
            writeJson(ex, 200, "{\"items\":[{\"id\":10,\"externalId\":\"ST-BLR-10\","
                    + "\"name\":\"Indiranagar SuperHub\",\"address\":\"100 Ft Rd\",\"geohash\":\"tdr1y\","
                    + "\"latitude\":12.97,\"longitude\":77.59,\"distanceKm\":0.8,\"operatorId\":\"TATA-PWR\","
                    + "\"operatorName\":\"Tata Power EZ\",\"status\":\"AVAILABLE\",\"pricePerKwh\":16.00,"
                    + "\"connectors\":[{\"connectorType\":\"CCS2\",\"maxPowerKw\":120,\"chargerCount\":2}]}],"
                    + "\"page\":0,\"size\":20,\"totalElements\":1,\"totalPages\":1,\"hasNext\":false,"
                    + "\"geohashPrefixes\":[\"tdr1y\"]}");
            return;
        }
        if ("/v1/stations/10".equals(path)) {
            writeJson(ex, 200, "{\"id\":10,\"externalId\":\"ST-BLR-10\",\"name\":\"Indiranagar SuperHub\","
                    + "\"address\":\"100 Ft Rd\",\"geohash\":\"tdr1y\",\"latitude\":12.97,\"longitude\":77.59,"
                    + "\"operatorId\":\"TATA-PWR\",\"operatorPk\":7,\"operatorName\":\"Tata Power EZ\","
                    + "\"active\":true,\"status\":\"AVAILABLE\",\"pricePerKwh\":16.00,"
                    + "\"chargers\":[{\"id\":101,\"stationId\":10,\"externalRef\":\"CH-101\","
                    + "\"connectorType\":\"CCS2\",\"powerKw\":120,\"status\":\"AVAILABLE\"}],"
                    + "\"connectors\":[{\"connectorType\":\"CCS2\",\"maxPowerKw\":120,\"chargerCount\":1}]}");
            return;
        }
        if ("/v1/operators/7".equals(path)) {
            writeJson(ex, 200, "{\"id\":7,\"operatorCode\":\"TATA-PWR\","
                    + "\"name\":\"Tata Power EZ\",\"status\":\"ACTIVE\"}");
            return;
        }
        if ("/availability".equals(path)) {
            if (DEGRADE_AVAILABILITY.get()) {
                writeJson(ex, 503, "{\"code\":\"AVAIL_DOWN\",\"message\":\"Redis timeout\"}");
                return;
            }
            String q = ex.getRequestURI().getQuery();
            String id = (q != null && q.contains("101")) ? "101" : "10";
            String status = "101".equals(id) ? "CHARGING" : "AVAILABLE";
            writeJson(ex, 200, "{\"items\":[{\"chargerId\":\"" + id + "\",\"status\":\"" + status + "\","
                    + "\"freeSlots\":3,\"stale\":false}],\"totalRequested\":1,\"knownCount\":1,\"unknownCount\":0}");
            return;
        }
        if ("/pricing/quote".equals(path)) {
            if (DEGRADE_PRICING.get()) {
                writeJson(ex, 500, "{\"code\":\"PRICING_ERR\",\"message\":\"Pricing unavailable\"}");
                return;
            }
            writeJson(ex, 200, "{\"quoteId\":\"q-10\",\"chargerId\":10,\"stationId\":10,"
                    + "\"strategyUsed\":\"PEAK_TOU\",\"basePricePerKwh\":16.00,\"multiplier\":1.22,"
                    + "\"quotedPricePerKwh\":19.50,\"sessionFee\":25.00,\"idleFeePerMin\":5.00,"
                    + "\"freeIdleMinutes\":10,\"gstRate\":0.18,\"estimatedKwh\":20.00,"
                    + "\"totalEstimatedAmount\":489.70,\"currency\":\"INR\"}");
            return;
        }
        if (path.startsWith("/pricing/tariffs/")) {
            writeJson(ex, 200, "{\"chargerId\":101,\"stationId\":10,\"operatorId\":7,"
                    + "\"basePricePerKwh\":16.00,\"sessionFee\":25.00,\"idleFeePerMin\":5.00,"
                    + "\"freeIdleMinutes\":10,\"gstRate\":0.18,\"currency\":\"INR\",\"source\":\"STATION\"}");
            return;
        }
        if ("/reservations".equals(path) && "GET".equals(ex.getRequestMethod())) {
            writeJson(ex, 200, "[{\"reservationId\":301,\"stationId\":10,\"chargerId\":101,"
                    + "\"userId\":\"42\",\"status\":\"CONFIRMED\",\"depositAmount\":300.00}]");
            return;
        }
        if ("/reservations".equals(path) && "POST".equals(ex.getRequestMethod())) {
            capture(reqHeaders, "book");
            if (CONFLICT_ON_BOOKING.get()) {
                writeJson(ex, 409, "{\"code\":\"SLOT_CONFLICT\",\"message\":\"Overlapping reservation\"}");
                return;
            }
            writeJson(ex, 201, "{\"reservationId\":302,\"chargerId\":101,\"userId\":\"42\","
                    + "\"status\":\"CONFIRMED\"}");
            return;
        }
        if ("/sessions".equals(path)) {
            writeJson(ex, 200, "[{\"sessionId\":900,\"reservationId\":301,\"chargerId\":101,"
                    + "\"userId\":\"42\",\"operatorCode\":\"TATA-PWR\",\"status\":\"ACTIVE\","
                    + "\"energyKwh\":12.500,\"currentPowerKw\":88.4}]");
            return;
        }
        if ("/sessions/900/live".equals(path)) {
            writeJson(ex, 200, "{\"sessionId\":900,\"chargerId\":101,\"status\":\"ACTIVE\","
                    + "\"energyKwh\":12.500,\"currentPowerKw\":88.4,\"socPercent\":68,\"costSoFar\":243.75}");
            return;
        }
        if ("/sessions/start".equals(path)) {
            capture(reqHeaders, "start");
            writeJson(ex, 201, "{\"sessionId\":901,\"chargerId\":101,\"userId\":\"42\",\"status\":\"ACTIVE\"}");
            return;
        }
        if ("/sessions/900/stop".equals(path)) {
            capture(reqHeaders, "stop");
            writeJson(ex, 200, "{\"sessionId\":900,\"chargerId\":101,\"userId\":\"42\",\"status\":\"COMPLETED\"}");
            return;
        }
        if ("/billing/invoices".equals(path)) {
            writeJson(ex, 200, "[{\"invoiceId\":801,\"invoiceNumber\":\"INV-801\",\"sessionId\":899,"
                    + "\"userId\":\"42\",\"totalAmount\":350.00,\"currency\":\"INR\"}]");
            return;
        }
        if ("/billing/invoices/899".equals(path)) {
            writeJson(ex, 200, "{\"invoiceId\":801,\"invoiceNumber\":\"INV-801\",\"sessionId\":899,"
                    + "\"userId\":\"42\",\"totalAmount\":350.00,\"currency\":\"INR\"}");
            return;
        }
        if ("/billing/invoices/999".equals(path)) {
            writeJson(ex, 200, "{\"invoiceId\":802,\"invoiceNumber\":\"INV-802\",\"sessionId\":999,"
                    + "\"userId\":\"777\",\"totalAmount\":150.00,\"currency\":\"INR\"}");
            return;
        }
        if ("/billing/invoices/899/pdf".equals(path)) {
            byte[] pdf = "%PDF-1.4\n%VoltGrid".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/pdf");
            ex.sendResponseHeaders(200, pdf.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(pdf);
            }
            return;
        }
        if ("/reservations/301/cancel".equals(path)) {
            writeJson(ex, 200, "{\"reservationId\":301,\"chargerId\":101,\"userId\":\"42\","
                    + "\"status\":\"CANCELLED\"}");
            return;
        }
        if ("/notifications/1/read".equals(path)) {
            writeJson(ex, 200, "{\"id\":1,\"userId\":\"42\",\"channel\":\"IN_APP\","
                    + "\"subject\":\"Reservation Confirmed\",\"status\":\"SENT\"}");
            return;
        }
        if ("/notifications".equals(path)) {
            if (DEGRADE_NOTIFICATIONS.get()) {
                writeJson(ex, 503, "{\"code\":\"NOTIF_DOWN\",\"message\":\"Down\"}");
                return;
            }
            writeJson(ex, 200, "[{\"id\":1,\"userId\":\"42\",\"channel\":\"IN_APP\","
                    + "\"subject\":\"Reservation Confirmed\"},{\"id\":2,\"userId\":\"42\","
                    + "\"channel\":\"IN_APP\",\"subject\":\"Session Started\"}]");
            return;
        }
        if ("/operators/health".equals(path)) {
            writeJson(ex, 200, "[{\"operatorCode\":\"TATA-PWR\",\"protocol\":\"OCPP_JSON\","
                    + "\"behaviorMode\":\"HEALTHY\",\"circuitBreakerState\":\"CLOSED\",\"chargerCount\":12}]");
            return;
        }
        if ("/settlements/payouts".equals(path)) {
            writeJson(ex, 200, "[{\"payoutId\":55,\"operatorId\":7,\"amount\":4200.00,"
                    + "\"currency\":\"INR\",\"status\":\"PAID\",\"ledgerTxnId\":\"PAYOUT-55\",\"sessionCount\":3}]");
            return;
        }
        writeJson(ex, 404, "{\"code\":\"NOT_FOUND\",\"message\":\"Stub path not matched: " + path + "\"}");
    }

    private static void capture(Headers headers, String prefix) {
        String auth = headers.getFirst(HttpHeaders.AUTHORIZATION);
        if (auth != null) {
            CAPTURED_HEADERS.put(prefix + ":Authorization", auth);
        }
        String idem = headers.getFirst("Idempotency-Key");
        if (idem != null) {
            CAPTURED_HEADERS.put(prefix + ":Idempotency-Key", idem);
        }
        String trace = headers.getFirst("X-Trace-Id");
        if (trace != null) {
            CAPTURED_HEADERS.put(prefix + ":X-Trace-Id", trace);
        }
        String internal = headers.getFirst("X-Internal-Token");
        if (internal != null) {
            CAPTURED_HEADERS.put(prefix + ":X-Internal-Token", internal);
        }
    }

    private static void writeJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
