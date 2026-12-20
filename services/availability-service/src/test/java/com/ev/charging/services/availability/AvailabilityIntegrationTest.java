package com.ev.charging.services.availability;

import com.ev.charging.services.availability.dto.BatchAvailabilityResponse;
import com.ev.charging.services.availability.dto.BatchStatusUpdateRequest;
import com.ev.charging.services.availability.dto.ChargerAvailabilityDto;
import com.ev.charging.services.availability.dto.ChargerStatusUpdateRequest;
import com.ev.charging.services.availability.model.ChargerAvailabilityStatus;
import com.ev.charging.services.availability.service.AvailabilityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.kafka.bootstrap-servers=localhost:9092"
})
class AvailabilityIntegrationTest {

    @Container
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("voltgrid.redis.host", redis::getHost);
        registry.add("voltgrid.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
    }

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void batchEndpointReturnsMultipleChargersAndUnrefreshedStatusExpiresToUnknown() throws Exception {
        restTemplate.postForEntity(
                "/availability/status",
                new ChargerStatusUpdateRequest("ch_b1", ChargerAvailabilityStatus.AVAILABLE, 2, 20L),
                ChargerAvailabilityDto.class);
        restTemplate.postForEntity(
                "/availability/status",
                new ChargerStatusUpdateRequest("ch_b2", ChargerAvailabilityStatus.CHARGING, 0, 20L),
                ChargerAvailabilityDto.class);
        restTemplate.postForEntity(
                "/availability/status",
                new ChargerStatusUpdateRequest("ch_expiring", ChargerAvailabilityStatus.AVAILABLE, 1, 1L),
                ChargerAvailabilityDto.class);
        restTemplate.postForEntity(
                "/availability/status",
                new ChargerStatusUpdateRequest("ch_default_ttl", ChargerAvailabilityStatus.AVAILABLE, 1, null),
                ChargerAvailabilityDto.class);

        Long defaultTtl = redisTemplate.getExpire(AvailabilityService.redisKey("ch_default_ttl"), TimeUnit.SECONDS);
        assertThat(defaultTtl).isNotNull().isBetween(20L, 30L);

        ResponseEntity<BatchAvailabilityResponse> initial = restTemplate.getForEntity(
                "/availability?chargerIds=ch_b1,ch_b2,ch_expiring,ch_never_reported",
                BatchAvailabilityResponse.class);
        assertThat(initial.getStatusCode()).isEqualTo(HttpStatus.OK);
        BatchAvailabilityResponse body = initial.getBody();
        assertThat(body).isNotNull();
        assertThat(body.totalRequested()).isEqualTo(4);
        assertThat(body.knownCount()).isEqualTo(3);
        assertThat(body.unknownCount()).isEqualTo(1);

        Map<String, ChargerAvailabilityDto> byId = body.items().stream()
                .collect(Collectors.toMap(ChargerAvailabilityDto::chargerId, Function.identity()));
        assertThat(byId.get("ch_b1").status()).isEqualTo(ChargerAvailabilityStatus.AVAILABLE);
        assertThat(byId.get("ch_b1").freeSlots()).isEqualTo(2);
        assertThat(byId.get("ch_b2").status()).isEqualTo(ChargerAvailabilityStatus.CHARGING);
        assertThat(byId.get("ch_expiring").status()).isEqualTo(ChargerAvailabilityStatus.AVAILABLE);
        assertThat(byId.get("ch_never_reported").status()).isEqualTo(ChargerAvailabilityStatus.UNKNOWN);
        assertThat(byId.get("ch_never_reported").stale()).isTrue();

        // Allow 1-second TTL entry to expire naturally in Redis
        Thread.sleep(1300L);

        ResponseEntity<BatchAvailabilityResponse> afterExpiry = restTemplate.getForEntity(
                "/availability?chargerIds=ch_b1,ch_expiring",
                BatchAvailabilityResponse.class);
        assertThat(afterExpiry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(afterExpiry.getBody()).isNotNull();
        Map<String, ChargerAvailabilityDto> afterMap = afterExpiry.getBody().items().stream()
                .collect(Collectors.toMap(ChargerAvailabilityDto::chargerId, Function.identity()));
        assertThat(afterMap.get("ch_b1").status()).isEqualTo(ChargerAvailabilityStatus.AVAILABLE);
        assertThat(afterMap.get("ch_expiring").status()).isEqualTo(ChargerAvailabilityStatus.UNKNOWN);
        assertThat(afterMap.get("ch_expiring").freeSlots()).isZero();
        assertThat(afterMap.get("ch_expiring").stale()).isTrue();

        ResponseEntity<String> prom = restTemplate.getForEntity("/actuator/prometheus", String.class);
        assertThat(prom.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(prom.getBody())
                .contains("voltgrid_availability_updates_total")
                .contains("voltgrid_availability_queries_total")
                .contains("voltgrid_availability_unknown_total");
    }

    @Test
    void handlesAtLeast1000StatusUpdatesPerSecond() throws Exception {
        String baseUrl = "http://localhost:" + port + "/availability/status";
        String batchUrl = "/availability/status/batch";

        int singleTotal = 1500;
        String[] singlePayloads = new String[singleTotal];
        for (int i = 0; i < singleTotal; i++) {
            singlePayloads[i] = objectMapper.writeValueAsString(new ChargerStatusUpdateRequest(
                    "ch_perf_" + i,
                    (i % 2 == 0) ? ChargerAvailabilityStatus.AVAILABLE : ChargerAvailabilityStatus.OCCUPIED,
                    (i % 2 == 0) ? 1 : 0,
                    25L));
        }

        double singleRate;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            HttpClient client = HttpClient.newBuilder()
                    .version(HttpClient.Version.HTTP_1_1)
                    .connectTimeout(Duration.ofSeconds(5))
                    .executor(executor)
                    .build();
            Semaphore inflightLimit = new Semaphore(64);
            URI uri = URI.create(baseUrl);

            // Warm up the exact HttpClient + Tomcat + Lettuce connection path before measuring
            List<CompletableFuture<HttpResponse<Void>>> warmup = new ArrayList<>(200);
            for (int i = 0; i < 200; i++) {
                inflightLimit.acquire();
                HttpRequest req = HttpRequest.newBuilder(uri)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(singlePayloads[i % singleTotal]))
                        .build();
                warmup.add(client.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                        .whenComplete((r, ex) -> inflightLimit.release()));
            }
            for (CompletableFuture<HttpResponse<Void>> f : warmup) {
                assertThat(f.get(15, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
            }

            List<CompletableFuture<HttpResponse<Void>>> futures = new ArrayList<>(singleTotal);
            long startNs = System.nanoTime();
            for (int i = 0; i < singleTotal; i++) {
                inflightLimit.acquire();
                HttpRequest req = HttpRequest.newBuilder(uri)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(singlePayloads[i]))
                        .build();
                CompletableFuture<HttpResponse<Void>> f = client.sendAsync(req, HttpResponse.BodyHandlers.discarding())
                        .whenComplete((r, ex) -> inflightLimit.release());
                futures.add(f);
            }
            for (CompletableFuture<HttpResponse<Void>> f : futures) {
                HttpResponse<Void> resp = f.get(15, TimeUnit.SECONDS);
                assertThat(resp.statusCode()).isEqualTo(200);
            }
            long elapsedNs = System.nanoTime() - startNs;
            singleRate = singleTotal / (elapsedNs / 1_000_000_000.0);
            System.out.printf("AVAILABILITY_THROUGHPUT_SINGLE_HTTP updates=%d elapsedMs=%.2f ratePerSec=%.2f%n",
                    singleTotal, elapsedNs / 1_000_000.0, singleRate);
        }

        // Also benchmark batch pipelined ingestion (5,000 updates across 10 batches of 500)
        int batchCount = 10;
        int batchSize = 500;
        List<BatchStatusUpdateRequest> batches = new ArrayList<>(batchCount);
        for (int b = 0; b < batchCount; b++) {
            List<ChargerStatusUpdateRequest> items = new ArrayList<>(batchSize);
            for (int j = 0; j < batchSize; j++) {
                items.add(new ChargerStatusUpdateRequest(
                        "ch_batch_perf_" + (b * batchSize + j),
                        ChargerAvailabilityStatus.AVAILABLE,
                        2,
                        25L));
            }
            batches.add(new BatchStatusUpdateRequest(items));
        }

        long batchStartNs = System.nanoTime();
        for (BatchStatusUpdateRequest req : batches) {
            ResponseEntity<String> r = restTemplate.postForEntity(batchUrl, req, String.class);
            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        long batchElapsedNs = System.nanoTime() - batchStartNs;
        int batchTotalUpdates = batchCount * batchSize;
        double batchRate = batchTotalUpdates / (batchElapsedNs / 1_000_000_000.0);
        System.out.printf("AVAILABILITY_THROUGHPUT_BATCH_HTTP updates=%d elapsedMs=%.2f ratePerSec=%.2f%n",
                batchTotalUpdates, batchElapsedNs / 1_000_000.0, batchRate);
        assertThat(Math.max(singleRate, batchRate)).isGreaterThanOrEqualTo(1000.0);
        assertThat(batchRate).isGreaterThanOrEqualTo(1000.0);
    }
}
