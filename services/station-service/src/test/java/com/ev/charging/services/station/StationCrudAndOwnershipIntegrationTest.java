package com.ev.charging.services.station;

import com.ev.charging.services.model.Charger;
import com.ev.charging.services.model.Operator;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.station.dto.ChargerDto;
import com.ev.charging.services.station.dto.ChargerRequest;
import com.ev.charging.services.station.dto.OperatorDto;
import com.ev.charging.services.station.dto.OperatorRequest;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationRequest;
import com.ev.charging.services.station.dto.TariffDto;
import com.ev.charging.services.station.dto.TariffRequest;
import com.ev.charging.shared.config.VoltgridProperties;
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
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import javax.crypto.SecretKey;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        classes = StationApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092",
        "station.seed.enabled=false"
})
class StationCrudAndOwnershipIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private VoltgridProperties voltgridProperties;

    @BeforeEach
    void setUp() {
        restTemplate.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    void operatorManagesOnlyOwnStationsAndDetailReturnsChargersConnectorsAndTariff() {
        String opAToken = mintToken(101L, "opA@voltgrid.in", "opA", "OPERATOR");
        String opBToken = mintToken(202L, "opB@voltgrid.in", "opB", "OPERATOR");
        String driverToken = mintToken(303L, "driver@voltgrid.in", "driver", "DRIVER");

        ResponseEntity<String> unauthCreate = restTemplate.postForEntity(
                "/v1/operators",
                new OperatorRequest("OP-UNAUTH", "Unauth", Operator.ApiType.REST, new BigDecimal("10.00"), null),
                String.class);
        assertThat(unauthCreate.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<String> driverCreate = restTemplate.exchange(
                "/v1/operators",
                HttpMethod.POST,
                new HttpEntity<>(
                        new OperatorRequest("OP-DRV", "DriverOp", Operator.ApiType.REST,
                                new BigDecimal("10.00"), null),
                        bearer(driverToken)),
                String.class);
        assertThat(driverCreate.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<OperatorDto> opAResp = restTemplate.exchange(
                "/v1/operators",
                HttpMethod.POST,
                new HttpEntity<>(
                        new OperatorRequest("OP-CRUD-A", "ChargeZone Pune", Operator.ApiType.REST,
                                new BigDecimal("10.00"), null),
                        bearer(opAToken)),
                OperatorDto.class);
        assertThat(opAResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long operatorAId = opAResp.getBody().id();

        ResponseEntity<TariffDto> tariffResp = restTemplate.exchange(
                "/v1/tariffs",
                HttpMethod.POST,
                new HttpEntity<>(
                        new TariffRequest(
                                operatorAId,
                                null,
                                null,
                                new BigDecimal("18.5000"),
                                new BigDecimal("2.5000"),
                                Instant.now().minus(1, ChronoUnit.HOURS),
                                Instant.now().plus(30, ChronoUnit.DAYS)),
                        bearer(opAToken)),
                TariffDto.class);
        assertThat(tariffResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<StationDetailDto> stationResp = restTemplate.exchange(
                "/v1/stations",
                HttpMethod.POST,
                new HttpEntity<>(
                        new StationRequest(
                                "ST-CRUD-1",
                                "Hinjewadi Hub",
                                "Phase 1, Pune",
                                18.5913,
                                73.7389,
                                Station.ConnectorType.CCS2,
                                60,
                                18.5,
                                operatorAId,
                                true,
                                Station.ConnectorStatus.AVAILABLE),
                        bearer(opAToken)),
                StationDetailDto.class);
        assertThat(stationResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long stationId = stationResp.getBody().id();

        ResponseEntity<ChargerDto> chargerResp = restTemplate.exchange(
                "/v1/stations/" + stationId + "/chargers",
                HttpMethod.POST,
                new HttpEntity<>(
                        new ChargerRequest("CH-CRUD-1", Charger.ConnectorType.CCS2, 120,
                                Charger.ChargerStatus.AVAILABLE),
                        bearer(opAToken)),
                ChargerDto.class);
        assertThat(chargerResp.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Long chargerId = chargerResp.getBody().id();

        ResponseEntity<StationDetailDto> detailResp = restTemplate.getForEntity(
                "/v1/stations/" + stationId, StationDetailDto.class);
        assertThat(detailResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        StationDetailDto detail = detailResp.getBody();
        assertThat(detail).isNotNull();
        assertThat(detail.chargers()).hasSize(1);
        assertThat(detail.chargers().getFirst().externalRef()).isEqualTo("CH-CRUD-1");
        assertThat(detail.connectors()).hasSize(1);
        assertThat(detail.connectors().getFirst().connectorType()).isEqualTo("CCS2");
        assertThat(detail.connectors().getFirst().maxPowerKw()).isEqualTo(120);
        assertThat(detail.activeTariff()).isNotNull();
        assertThat(detail.activeTariff().basePricePerKwh()).isEqualByComparingTo("18.5000");

        ResponseEntity<String> opBUpdateStation = restTemplate.exchange(
                "/v1/stations/" + stationId,
                HttpMethod.PUT,
                new HttpEntity<>(
                        new StationRequest(
                                "ST-CRUD-1", "Hijacked", "Pune", 18.5913, 73.7389,
                                Station.ConnectorType.CCS2, 60, 18.5, operatorAId, true, null),
                        bearer(opBToken)),
                String.class);
        assertThat(opBUpdateStation.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(opBUpdateStation.getBody()).contains("FORBIDDEN");

        ResponseEntity<String> opBAddCharger = restTemplate.exchange(
                "/v1/stations/" + stationId + "/chargers",
                HttpMethod.POST,
                new HttpEntity<>(
                        new ChargerRequest("CH-HIJACK", Charger.ConnectorType.TYPE_2, 22, null),
                        bearer(opBToken)),
                String.class);
        assertThat(opBAddCharger.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> opBDeleteStation = restTemplate.exchange(
                "/v1/stations/" + stationId,
                HttpMethod.DELETE,
                new HttpEntity<>(bearer(opBToken)),
                String.class);
        assertThat(opBDeleteStation.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<String> invalidLat = restTemplate.exchange(
                "/v1/stations",
                HttpMethod.POST,
                new HttpEntity<>(
                        new StationRequest(
                                "ST-BAD", "Bad Lat", "Pune", 120.0, 73.7389,
                                Station.ConnectorType.CCS2, 60, 18.5, operatorAId, true, null),
                        bearer(opAToken)),
                String.class);
        assertThat(invalidLat.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalidLat.getBody()).contains("VALIDATION_ERROR");

        ResponseEntity<Void> opADeleteCharger = restTemplate.exchange(
                "/v1/stations/" + stationId + "/chargers/" + chargerId,
                HttpMethod.DELETE,
                new HttpEntity<>(bearer(opAToken)),
                Void.class);
        assertThat(opADeleteCharger.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    private String mintToken(Long userId, String email, String username, String role) {
        SecretKey key = Keys.hmacShaKeyFor(
                voltgridProperties.getSecurity().getJwtSecret().getBytes(StandardCharsets.UTF_8));
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(userId.toString())
                .claim("email", email)
                .claim("username", username)
                .claim("role", role)
                .claim("token_type", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(900)))
                .signWith(key)
                .compact();
    }

    private HttpHeaders bearer(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return headers;
    }
}
