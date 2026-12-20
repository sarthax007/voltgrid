package com.ev.charging.services.station.service;

import com.ev.charging.services.station.geo.GeohashUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Deterministic bulk seeder for 5,000 stations and 20,000 chargers across Indian metros.
 */
@Service
@RequiredArgsConstructor
public class StationSeedService implements ApplicationRunner {

    private static final int DEFAULT_STATION_COUNT = 5000;
    private static final int CHARGERS_PER_STATION = 4;

    private static final double[][] CITY_CENTERS = {
            {18.5913, 73.7389}, // Pune (Hinjewadi)
            {19.0760, 72.8777}, // Mumbai
            {12.9716, 77.5946}, // Bengaluru
            {28.6139, 77.2090}, // Delhi-NCR
            {17.3850, 78.4867}  // Hyderabad
    };

    private static final String[] CONNECTORS = {"CCS2", "CCS", "TYPE_2", "CHADEMO", "TESLA", "J1772"};
    private static final int[] POWERS = {22, 50, 60, 120, 150, 250};
    private static final double[] PRICES = {12.5, 15.0, 18.5, 21.0, 24.5, 26.0};

    private final JdbcTemplate jdbcTemplate;

    @Value("${station.seed.enabled:false}")
    private boolean seedEnabled;

    @Override
    public void run(ApplicationArguments args) {
        if (seedEnabled) {
            seedChargersIfEmpty(DEFAULT_STATION_COUNT, CHARGERS_PER_STATION);
        }
    }

    @Transactional
    public int seedChargersIfEmpty(int stationCount, int chargersPerStation) {
        Integer existing = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM station_schema.chargers", Integer.class);
        if (existing != null && existing >= stationCount * chargersPerStation) {
            return existing;
        }

        List<Long> operatorIds = ensureSeedOperators();
        Random random = new Random(20261220L);

        List<Object[]> stationRows = new ArrayList<>(stationCount);
        for (int i = 0; i < stationCount; i++) {
            double[] city = CITY_CENTERS[i % CITY_CENTERS.length];
            double spread = i < 250 ? 0.10 : 0.36;
            double latOffset = (random.nextDouble() - 0.5) * spread;
            double lngOffset = (random.nextDouble() - 0.5) * spread;
            double lat = city[0] + latOffset;
            double lng = city[1] + lngOffset;
            String geohash = GeohashUtil.encode(lat, lng, 7);
            String connector = CONNECTORS[(i / CITY_CENTERS.length) % CONNECTORS.length];
            int power = POWERS[(i + (i / CITY_CENTERS.length)) % POWERS.length];
            double price = PRICES[(i + (i / 10)) % PRICES.length];
            int opIdx = i % operatorIds.size();
            String opCode = "SEED-OP-" + (opIdx + 1);

            stationRows.add(new Object[] {
                    "SEED-ST-" + (i + 1),
                    "VoltGrid Hub #" + (i + 1),
                    "Sector " + ((i % 40) + 1) + ", EV Corridor",
                    geohash,
                    lat,
                    lng,
                    connector,
                    power,
                    price,
                    opCode,
                    operatorIds.get(opIdx),
                    true,
                    "AVAILABLE"
            });
        }

        jdbcTemplate.batchUpdate(
                """
                INSERT INTO station_schema.stations (
                    external_id, name, address, geohash, latitude, longitude,
                    connector_type, power_kw, price_per_kwh, operator_id, operator_pk, is_active, status
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (external_id) DO NOTHING
                """,
                stationRows);

        List<Long> stationIds = jdbcTemplate.queryForList(
                "SELECT id FROM station_schema.stations WHERE external_id LIKE 'SEED-ST-%' ORDER BY id ASC",
                Long.class);

        List<Object[]> chargerRows = new ArrayList<>(stationIds.size() * chargersPerStation);
        for (int sIdx = 0; sIdx < stationIds.size(); sIdx++) {
            Long stationId = stationIds.get(sIdx);
            for (int cIdx = 0; cIdx < chargersPerStation; cIdx++) {
                String conn = CONNECTORS[(sIdx + cIdx) % CONNECTORS.length];
                int power = POWERS[(sIdx * 2 + cIdx * 3) % POWERS.length];
                chargerRows.add(new Object[] {
                        stationId,
                        "SEED-CH-" + stationId + "-" + (cIdx + 1),
                        conn,
                        power,
                        "AVAILABLE"
                });
            }
        }

        jdbcTemplate.batchUpdate(
                """
                INSERT INTO station_schema.chargers (
                    station_id, external_ref, connector_type, power_kw, status
                ) VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (external_ref) DO NOTHING
                """,
                chargerRows);

        Integer finalCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM station_schema.chargers", Integer.class);
        return finalCount != null ? finalCount : 0;
    }

    private List<Long> ensureSeedOperators() {
        String[] names = {"Tata Power EZ", "Statiq", "ChargeZone", "Ather Grid", "Zeon Charging"};
        List<Long> ids = new ArrayList<>(names.length);
        Instant now = Instant.now().minus(1, ChronoUnit.DAYS);
        for (int i = 0; i < names.length; i++) {
            String code = "SEED-OP-" + (i + 1);
            jdbcTemplate.update(
                    """
                    INSERT INTO station_schema.operators (operator_code, owner_user_id, name, api_type, commission_pct)
                    VALUES (?, ?, ?, 'REST', 10.00)
                    ON CONFLICT (operator_code) DO NOTHING
                    """,
                    code,
                    1000L + i,
                    names[i]);
            Long id = jdbcTemplate.queryForObject(
                    "SELECT id FROM station_schema.operators WHERE operator_code = ?",
                    Long.class,
                    code);
            ids.add(id);

            Integer tariffCount = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM station_schema.tariffs WHERE operator_id = ? AND station_id IS NULL",
                    Integer.class,
                    id);
            if (tariffCount == null || tariffCount == 0) {
                jdbcTemplate.update(
                        """
                        INSERT INTO station_schema.tariffs (
                            operator_id, base_price_per_kwh, idle_fee_per_min, valid_from
                        ) VALUES (?, ?, 2.0000, ?)
                        """,
                        id,
                        PRICES[i % PRICES.length],
                        Timestamp.from(now));
            }
        }
        return ids;
    }
}
