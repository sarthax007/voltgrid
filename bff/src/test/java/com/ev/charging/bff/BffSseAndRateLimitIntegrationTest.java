package com.ev.charging.bff;

import com.ev.charging.shared.kafka.KafkaTopics;
import com.ev.charging.shared.kafka.events.ChargerStatusUpdatedEvent;
import com.ev.charging.shared.kafka.events.MeterValueEvent;
import com.ev.charging.shared.kafka.events.SessionLifecycleEvent;
import com.ev.charging.shared.model.ErrorBody;
import com.ev.charging.shared.model.EventEnvelope;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import javax.crypto.SecretKey;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "spring.kafka.admin.auto-create=true",
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.consumer.group-id=bff-sse-it-group",
        "spring.kafka.producer.properties.max.block.ms=10000",
        "spring.kafka.producer.properties.delivery.timeout.ms=10000",
        "bff.sse.enabled=true",
        "bff.sse.heartbeat-initial-delay-ms=600000",
        "bff.sse.heartbeat-interval-ms=600000",
        "bff.rate-limit.enabled=true",
        "bff.rate-limit.fail-open=true",
        "bff.rate-limit.read-route.capacity=3",
        "bff.rate-limit.read-route.refill-tokens-per-second=5.0",
        "bff.rate-limit.auth-route.capacity=2",
        "bff.rate-limit.auth-route.refill-tokens-per-second=1.0",
        "bff.rate-limit.stream-route.capacity=20",
        "bff.rate-limit.stream-route.refill-tokens-per-second=10.0"
})
class BffSseAndRateLimitIntegrationTest {

    private static final String JWT_SECRET = "voltgrid-test-jwt-secret-key-at-least-32-chars";
    private static final HttpServer STATION_STUB;

    static {
        try {
            STATION_STUB = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            STATION_STUB.setExecutor(Executors.newCachedThreadPool());
            STATION_STUB.createContext("/", BffSseAndRateLimitIntegrationTest::handleStub);
            STATION_STUB.start();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start station stub", ex);
        }
    }

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Container
    static KafkaContainer kafka = new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.5.0"));

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("voltgrid.kafka.bootstrap-servers", kafka::getBootstrapServers);
        registry.add("spring.kafka.bootstrap-servers", kafka::getBootstrapServers);
        String stubUrl = "http://127.0.0.1:" + STATION_STUB.getAddress().getPort();
        registry.add("bff.clients.station-base-url", () -> stubUrl);
        registry.add("bff.clients.availability-base-url", () -> stubUrl);
        registry.add("bff.clients.pricing-base-url", () -> stubUrl);
    }

    @AfterAll
    static void stopStub() {
        STATION_STUB.stop(0);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private KafkaListenerEndpointRegistry listenerEndpointRegistry;

    @Test
    void streamsKafkaEventsOverSseAndEnforcesRedisTokenBucketRateLimit() throws Exception {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        waitForKafkaAssignment();

        // 1. Unauthenticated session SSE stream returns 401 JSON ErrorBody cleanly
        ResponseEntity<ErrorBody> unauthSse = restTemplate.getForEntity(
                "/api/v1/bff/stream/sessions/501", ErrorBody.class);
        assertThat(unauthSse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // 2. Station SSE stream delivers live charger.status.updated events from Kafka
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest stationReq = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/bff/stream/stations/10"))
                .header("Accept", "text/event-stream")
                .GET()
                .build();
        HttpResponse<java.io.InputStream> stationStream = httpClient.send(
                stationReq, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(stationStream.statusCode()).isEqualTo(200);

        StringBuilder stationLog = new StringBuilder();
        CompletableFuture<Void> stationReader = readSseUntil(
                stationStream, stationLog, "\"CHARGING\"", 10_000L);
        awaitSubstring(stationLog, "event:connected", 5_000L);

        kafkaTemplate.send(
                KafkaTopics.CHARGER_STATUS_UPDATED,
                "101",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.CHARGER_STATUS_UPDATED,
                        "tr-sse-st-1",
                        "availability-service",
                        new ChargerStatusUpdatedEvent("101", 10L, "CHARGING", 1, Instant.now())))).get();
        stationReader.get(10, TimeUnit.SECONDS);
        assertThat(stationLog.toString()).contains("charger.status.updated").contains("\"CHARGING\"");
        stationStream.body().close();

        // 3. Session SSE stream delivers live meter telemetry and closes automatically on session.completed
        String driverJwt = mintDriverJwt("42");
        HttpRequest sessionReq = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/v1/bff/stream/sessions/501"))
                .header("Accept", "text/event-stream")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + driverJwt)
                .GET()
                .build();
        HttpResponse<java.io.InputStream> sessionStream = httpClient.send(
                sessionReq, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(sessionStream.statusCode()).isEqualTo(200);

        StringBuilder sessionLog = new StringBuilder();
        CompletableFuture<Void> sessionReader = readSseUntil(
                sessionStream, sessionLog, "\"COMPLETED\"", 12_000L);
        awaitSubstring(sessionLog, "event:connected", 5_000L);

        kafkaTemplate.send(
                KafkaTopics.METER_VALUES,
                "501",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.METER_VALUES,
                        "tr-sse-m-1",
                        "operator-adapter-service",
                        new MeterValueEvent(501L, "101", "TATA-PWR", 94.5, 14.25, 400.0, 236.0, 74, Instant.now()))))
                .get();
        awaitSubstring(sessionLog, "94.5", 8_000L);
        assertThat(sessionLog.toString()).contains("94.5").contains("14.25");

        kafkaTemplate.send(
                KafkaTopics.SESSION_COMPLETED,
                "501",
                objectMapper.writeValueAsString(EventEnvelope.of(
                        KafkaTopics.SESSION_COMPLETED,
                        "tr-sse-end-1",
                        "session-service",
                        new SessionLifecycleEvent(501L, 301L, 101L, "42", "COMPLETED", 14.25))))
                .get();
        sessionReader.get(10, TimeUnit.SECONDS);
        assertThat(sessionLog.toString()).contains("session.completed").contains("\"COMPLETED\"");
        sessionStream.body().close();

        // 4. Redis token-bucket rate limiter allows burst, returns 429 + Retry-After, then refills cleanly
        String rateKeyUrl = "/api/v1/bff/stations/explore?lat=12.97&lng=77.59";
        for (int i = 0; i < 3; i++) {
            ResponseEntity<String> ok = restTemplate.getForEntity(rateKeyUrl, String.class);
            assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(ok.getHeaders().getFirst("X-RateLimit-Remaining")).isNotNull();
        }

        ResponseEntity<ErrorBody> limited = restTemplate.getForEntity(rateKeyUrl, ErrorBody.class);
        assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(limited.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
        assertThat(limited.getHeaders().getFirst("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(limited.getBody()).isNotNull();
        assertThat(limited.getBody().getCode()).isEqualTo("RATE_LIMIT_EXCEEDED");

        // Wait 350ms for refill-tokens-per-second=5.0 to replenish at least 1 token
        Thread.sleep(350L);
        ResponseEntity<String> recovered = restTemplate.getForEntity(rateKeyUrl, String.class);
        assertThat(recovered.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 5. Stopping Redis fails open gracefully instead of breaking BFF traffic
        redis.stop();
        ResponseEntity<String> failOpen = restTemplate.getForEntity(rateKeyUrl, String.class);
        assertThat(failOpen.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    private static CompletableFuture<Void> readSseUntil(
            HttpResponse<java.io.InputStream> response,
            StringBuilder buffer,
            String stopToken,
            long timeoutMs) {
        return CompletableFuture.runAsync(() -> {
            long deadline = System.currentTimeMillis() + timeoutMs;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
                String line;
                while (System.currentTimeMillis() < deadline && (line = reader.readLine()) != null) {
                    synchronized (buffer) {
                        buffer.append(line).append('\n');
                        if (buffer.indexOf(stopToken) >= 0) {
                            return;
                        }
                    }
                }
            } catch (IOException ignored) {
                // Stream closed cleanly
            }
        });
    }

    private static void awaitSubstring(StringBuilder buffer, String token, long timeoutMs)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            synchronized (buffer) {
                if (buffer.indexOf(token) >= 0) {
                    return;
                }
            }
            Thread.sleep(50L);
        }
        synchronized (buffer) {
            assertThat(buffer.toString()).contains(token);
        }
    }

    private void waitForKafkaAssignment() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            boolean assigned = listenerEndpointRegistry.getListenerContainers().stream()
                    .map(MessageListenerContainer::getAssignedPartitions)
                    .allMatch(parts -> parts != null && !parts.isEmpty());
            if (assigned) {
                return;
            }
            Thread.sleep(100L);
        }
    }

    private String mintDriverJwt(String userId) {
        SecretKey key = Keys.hmacShaKeyFor(JWT_SECRET.getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        return Jwts.builder()
                .id(UUID.randomUUID().toString())
                .subject(userId)
                .claim("role", "DRIVER")
                .claim("token_type", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(600)))
                .signWith(key)
                .compact();
    }

    private static void handleStub(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if ("/v1/stations/search".equals(path)) {
            writeJson(ex, 200, "{\"items\":[],\"page\":0,\"size\":20,\"totalElements\":0,"
                    + "\"totalPages\":0,\"hasNext\":false,\"geohashPrefixes\":[]}");
            return;
        }
        writeJson(ex, 200, "{}");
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
