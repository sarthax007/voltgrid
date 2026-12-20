package com.ev.charging.services.station.service;

import com.ev.charging.services.model.Charger;
import com.ev.charging.services.model.Operator;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.model.Tariff;
import com.ev.charging.services.repository.ChargerRepository;
import com.ev.charging.services.repository.OperatorRepository;
import com.ev.charging.services.repository.StationRepository;
import com.ev.charging.services.repository.TariffRepository;
import com.ev.charging.services.station.dto.ConnectorSummaryDto;
import com.ev.charging.services.station.dto.StationSearchItemDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.dto.TariffDto;
import com.ev.charging.services.station.geo.GeohashUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class StationGeoSearchService {

    private static final double EARTH_RADIUS_KM = 6371.0;

    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final StationRepository stationRepository;
    private final ChargerRepository chargerRepository;
    private final OperatorRepository operatorRepository;
    private final TariffRepository tariffRepository;
    private final StationManagementService managementService;

    @Transactional(readOnly = true)
    public StationSearchPageDto search(
            double lat,
            double lng,
            double radiusKm,
            Station.ConnectorType connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size) {
        validateSearchParams(lat, lng, radiusKm, minPowerKw, minPrice, maxPrice, page, size);

        double[] box = GeohashUtil.boundingBox(lat, lng, radiusKm);
        int prefixLen = GeohashUtil.precisionForRadiusKm(radiusKm);
        List<String> prefixes = GeohashUtil.geohashPrefixesForRadius(lat, lng, radiusKm);

        String distanceExpr = "(" + EARTH_RADIUS_KM + " * 2.0 * ASIN(SQRT(LEAST(1.0, "
                + "POWER(SIN(RADIANS(s.latitude - :lat) / 2.0), 2) + "
                + "COS(RADIANS(:lat)) * COS(RADIANS(s.latitude)) * "
                + "POWER(SIN(RADIANS(s.longitude - :lng) / 2.0), 2)))))";

        StringBuilder whereClause = new StringBuilder("""
                WHERE s.is_active = TRUE
                  AND s.latitude BETWEEN :minLat AND :maxLat
                  AND s.longitude BETWEEN :minLng AND :maxLng
                  AND SUBSTRING(s.geohash, 1, :prefixLen) IN (:prefixes)
                """);

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("lat", lat)
                .addValue("lng", lng)
                .addValue("radiusKm", radiusKm)
                .addValue("minLat", box[0])
                .addValue("maxLat", box[1])
                .addValue("minLng", box[2])
                .addValue("maxLng", box[3])
                .addValue("prefixLen", prefixLen)
                .addValue("prefixes", prefixes)
                .addValue("limit", size)
                .addValue("offset", page * size);

        if (connector != null && minPowerKw != null) {
            whereClause.append("""
                    AND ((s.connector_type = :connector AND s.power_kw >= :minPower)
                         OR EXISTS (
                             SELECT 1 FROM station_schema.chargers c
                             WHERE c.station_id = s.id
                               AND c.connector_type = :connector
                               AND c.power_kw >= :minPower
                         ))
                    """);
            params.addValue("connector", connector.name());
            params.addValue("minPower", minPowerKw);
        } else if (connector != null) {
            whereClause.append("""
                    AND (s.connector_type = :connector
                         OR EXISTS (
                             SELECT 1 FROM station_schema.chargers c
                             WHERE c.station_id = s.id AND c.connector_type = :connector
                         ))
                    """);
            params.addValue("connector", connector.name());
        } else if (minPowerKw != null) {
            whereClause.append("""
                    AND (s.power_kw >= :minPower
                         OR EXISTS (
                             SELECT 1 FROM station_schema.chargers c
                             WHERE c.station_id = s.id AND c.power_kw >= :minPower
                         ))
                    """);
            params.addValue("minPower", minPowerKw);
        }

        if (minPrice != null) {
            whereClause.append(" AND s.price_per_kwh >= :minPrice");
            params.addValue("minPrice", minPrice);
        }
        if (maxPrice != null) {
            whereClause.append(" AND s.price_per_kwh <= :maxPrice");
            params.addValue("maxPrice", maxPrice);
        }

        String pageSql = "SELECT id, distance_km, COUNT(*) OVER() AS total_count FROM ("
                + "  SELECT s.id, " + distanceExpr + " AS distance_km "
                + "  FROM station_schema.stations s "
                + whereClause
                + ") candidates "
                + "WHERE distance_km <= :radiusKm "
                + "ORDER BY distance_km ASC, id ASC "
                + "LIMIT :limit OFFSET :offset";

        List<StationHit> hits = jdbcTemplate.query(pageSql, params, (rs, rowNum) -> new StationHit(
                rs.getLong("id"),
                rs.getDouble("distance_km"),
                rs.getLong("total_count")));

        long totalElements;
        if (!hits.isEmpty()) {
            totalElements = hits.getFirst().totalCount();
        } else if (page == 0) {
            totalElements = 0L;
        } else {
            String countSql = "SELECT COUNT(*) FROM ("
                    + "  SELECT s.id, " + distanceExpr + " AS distance_km "
                    + "  FROM station_schema.stations s "
                    + whereClause
                    + ") candidates WHERE distance_km <= :radiusKm";
            Long counted = jdbcTemplate.queryForObject(countSql, params, Long.class);
            totalElements = counted != null ? counted : 0L;
        }

        int totalPages = totalElements == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        boolean hasNext = (page + 1) < totalPages;
        if (hits.isEmpty()) {
            return new StationSearchPageDto(List.of(), page, size, totalElements, totalPages, hasNext, prefixes);
        }

        List<Long> stationIds = hits.stream().map(StationHit::id).toList();
        Map<Long, Station> stationMap = stationRepository.findAllById(stationIds).stream()
                .collect(Collectors.toMap(Station::getId, Function.identity()));

        Map<Long, List<Charger>> chargersByStation = chargerRepository.findByStationIdIn(stationIds).stream()
                .collect(Collectors.groupingBy(Charger::getStationId));

        List<Long> operatorIds = stationMap.values().stream()
                .map(Station::getOperatorPk)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<Long, Operator> operatorMap = operatorIds.isEmpty()
                ? Collections.emptyMap()
                : operatorRepository.findAllById(operatorIds).stream()
                        .collect(Collectors.toMap(Operator::getId, Function.identity()));

        Map<Long, List<Tariff>> tariffsByOperator = operatorIds.isEmpty()
                ? Collections.emptyMap()
                : tariffRepository.findByOperatorIdIn(operatorIds).stream()
                        .collect(Collectors.groupingBy(Tariff::getOperatorId));

        Instant now = Instant.now();
        List<StationSearchItemDto> items = hits.stream()
                .map(hit -> {
                    Station s = stationMap.get(hit.id());
                    if (s == null) {
                        return null;
                    }
                    List<Charger> chargers = chargersByStation.getOrDefault(s.getId(), List.of());
                    List<ConnectorSummaryDto> connectors = managementService.summarizeConnectors(s, chargers);
                    Operator op = s.getOperatorPk() != null ? operatorMap.get(s.getOperatorPk()) : null;
                    List<Tariff> opTariffs = s.getOperatorPk() != null
                            ? tariffsByOperator.getOrDefault(s.getOperatorPk(), List.of())
                            : List.of();
                    TariffDto activeTariff = managementService.resolveActiveTariff(s, opTariffs, now);
                    return new StationSearchItemDto(
                            s.getId(),
                            s.getExternalId(),
                            s.getName(),
                            s.getAddress(),
                            s.getGeohash(),
                            s.getLatitude(),
                            s.getLongitude(),
                            Math.round(hit.distanceKm() * 1000.0) / 1000.0,
                            s.getOperatorId(),
                            op != null ? op.getName() : s.getOperatorId(),
                            s.getStatus(),
                            s.getPricePerKwh(),
                            connectors,
                            activeTariff);
                })
                .filter(Objects::nonNull)
                .toList();

        return new StationSearchPageDto(items, page, size, totalElements, totalPages, hasNext, prefixes);
    }

    private void validateSearchParams(
            double lat,
            double lng,
            double radiusKm,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size) {
        if (lat < -90.0 || lat > 90.0 || lng < -180.0 || lng > 180.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "lat/lng coordinates are out of range");
        }
        if (radiusKm <= 0.0 || radiusKm > 200.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "radiusKm must be between 0 and 200");
        }
        if (minPowerKw != null && minPowerKw < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "minPowerKw must be >= 0");
        }
        if (minPrice != null && minPrice < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "minPrice must be >= 0");
        }
        if (maxPrice != null && maxPrice < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "maxPrice must be >= 0");
        }
        if (minPrice != null && maxPrice != null && minPrice > maxPrice) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "minPrice cannot exceed maxPrice");
        }
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page must be >= 0 and size in [1, 100]");
        }
    }

    private record StationHit(long id, double distanceKm, long totalCount) {
    }
}
