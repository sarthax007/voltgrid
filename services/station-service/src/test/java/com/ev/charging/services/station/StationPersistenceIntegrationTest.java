package com.ev.charging.services.station;

import com.ev.charging.services.model.Charger;
import com.ev.charging.services.model.Operator;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.model.Tariff;
import com.ev.charging.services.repository.ChargerRepository;
import com.ev.charging.services.repository.OperatorRepository;
import com.ev.charging.services.repository.StationRepository;
import com.ev.charging.services.repository.TariffRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(classes = StationApplication.class)
@Testcontainers
@TestPropertySource(properties = {
        "voltgrid.env=test",
        "voltgrid.security.jwt-secret=voltgrid-test-jwt-secret-key-at-least-32-chars",
        "voltgrid.security.internal-token-secret=voltgrid-test-internal-secret-at-least-32",
        "voltgrid.redis.host=localhost",
        "voltgrid.redis.port=6379",
        "voltgrid.kafka.bootstrap-servers=localhost:9092"
})
class StationPersistenceIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16");

    @Autowired
    private OperatorRepository operatorRepository;

    @Autowired
    private StationRepository stationRepository;

    @Autowired
    private ChargerRepository chargerRepository;

    @Autowired
    private TariffRepository tariffRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndReadsOperatorStationChargerAndTariffInStationSchema() {
        Operator operator = new Operator();
        operator.setOperatorCode("OP-CZ-01");
        operator.setName("ChargeZone");
        operator.setApiType(Operator.ApiType.REST);
        operator.setCommissionPct(new BigDecimal("10.00"));
        Operator savedOp = operatorRepository.save(operator);

        Station station = new Station();
        station.setExternalId("ST-HINJ-101");
        station.setName("Hinjewadi Phase 1 Hub");
        station.setAddress("Phase 1, Pune");
        station.setGeohash("tek2");
        station.setLatitude(18.5913);
        station.setLongitude(73.7389);
        station.setConnectorType(Station.ConnectorType.CCS);
        station.setPowerKw(60);
        station.setPricePerKwh(18.5);
        station.setOperatorId(savedOp.getOperatorCode());
        station.setOperatorPk(savedOp.getId());
        Station savedStation = stationRepository.save(station);

        Charger charger = new Charger();
        charger.setStationId(savedStation.getId());
        charger.setExternalRef("CH-HINJ-01");
        charger.setConnectorType(Charger.ConnectorType.CCS2);
        charger.setPowerKw(60);
        Charger savedCharger = chargerRepository.save(charger);

        Tariff tariff = new Tariff();
        tariff.setOperatorId(savedOp.getId());
        tariff.setStationId(savedStation.getId());
        tariff.setChargerId(savedCharger.getId());
        tariff.setBasePricePerKwh(new BigDecimal("18.5000"));
        tariff.setIdleFeePerMin(new BigDecimal("2.0000"));
        tariff.setValidFrom(Instant.now());
        Tariff savedTariff = tariffRepository.save(tariff);

        assertThat(operatorRepository.findByOperatorCode("OP-CZ-01")).isPresent();
        assertThat(stationRepository.searchByFilters("tek%", Station.ConnectorType.CCS, 50, 20.0)).hasSize(1);
        assertThat(chargerRepository.findByStationId(savedStation.getId())).hasSize(1);
        assertThat(tariffRepository.findByChargerId(savedCharger.getId())).hasSize(1);
        assertThat(savedTariff.getId()).isNotNull();

        List<String> schemas = jdbcTemplate.queryForList(
                "SELECT schema_name FROM information_schema.schemata "
                        + "WHERE schema_name NOT IN ('pg_catalog', 'information_schema', 'public') "
                        + "AND schema_name NOT LIKE 'pg_%'",
                String.class);
        assertThat(schemas).containsExactly("station_schema");
    }

    @Test
    void chargerForeignKeyRejectsUnknownStation() {
        Charger orphan = new Charger();
        orphan.setStationId(999999L);
        orphan.setExternalRef("CH-ORPHAN");
        orphan.setConnectorType(Charger.ConnectorType.CCS2);
        orphan.setPowerKw(60);

        assertThatThrownBy(() -> chargerRepository.saveAndFlush(orphan))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
