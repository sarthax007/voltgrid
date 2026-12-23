package com.ev.charging.services.station.service;

import com.ev.charging.services.model.Charger;
import com.ev.charging.services.model.Station;
import com.ev.charging.services.station.dto.ChargerDto;
import com.ev.charging.services.station.dto.ConnectorSummaryDto;
import com.ev.charging.services.station.dto.StationDetailDto;
import com.ev.charging.services.station.dto.StationSearchItemDto;
import com.ev.charging.services.station.dto.StationSearchPageDto;
import com.ev.charging.services.station.dto.TariffDto;
import com.ev.charging.services.station.geo.GeohashUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Discovers real-world public EV charging stations worldwide by merging Open Charge Map POIs
 * and OpenStreetMap Overpass stations, resolving real street addresses via Nominatim, caching
 * results in L1/Redis, and deduplicating coordinates within 50 meters.
 */
@Slf4j
@Service
public class GlobalOverpassEvService {

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final int MAX_RADIUS_METERS = 10_000;
    private static final int MIN_RADIUS_METERS = 500;
    private static final int MAX_NOMINATIM_LOOKUPS_PER_FETCH = 8;
    private static final long OCM_ID_OFFSET = 1_000_000_000_000L;
    private static final long VERIFIED_ID_OFFSET = 2_000_000_000_000L;
    private static final long MAPPLS_ID_OFFSET = 3_000_000_000_000L;
    private static final double DEFAULT_OSM_PRICE_PER_KWH = 18.00;
    private static final String USER_AGENT = "VoltGrid-EV-Aggregator/1.0 (+https://voltgrid.io)";
    private static final String DEFAULT_OCM_URL = "https://api.openchargemap.io/v3/poi/";
    private static final String DEFAULT_NOMINATIM_URL = "https://nominatim.openstreetmap.org/reverse";
    private static final String DEFAULT_MAPPLS_TOKEN_URL =
            "https://outpost.mapmyindia.com/api/security/oauth/token";
    private static final String DEFAULT_MAPPLS_NEARBY_URL =
            "https://atlas.mappls.com/api/places/nearby/json";
    private static final String VERIFIED_STATIONS_RESOURCE = "verified-india-ev-stations.json";
    private static final String REDIS_OVERPASS_PREFIX = "voltgrid:station:overpass:";
    private static final Pattern NUMBER_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private final StationGeoSearchService geoSearchService;
    private final OsmStationDetailStore detailStore;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final RestClient overpassClient;
    private final boolean enabled;
    private final String overpassUrl;
    private final String fallbackOverpassUrl;
    private final String ocmApiKey;
    private final String ocmUrl;
    private final String nominatimReverseUrl;
    private final boolean nominatimEnabled;
    private final boolean verifiedCatalogEnabled;
    private final String mapplsClientId;
    private final String mapplsClientSecret;
    private final String mapplsTokenUrl;
    private final String mapplsNearbyUrl;
    private final Duration cacheTtl;
    private final Cache<String, StationSearchPageDto> localOverpassCache;
    private final Cache<String, String> nominatimAddressCache;
    private final Cache<String, String> mapplsTokenCache;
    private final List<VerifiedIndiaStationEntry> verifiedIndiaStations;
    private final AtomicLong redisBackoffUntilMs = new AtomicLong(0L);

    @Autowired
    public GlobalOverpassEvService(
            StationGeoSearchService geoSearchService,
            OsmStationDetailStore detailStore,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            @Value("${station.overpass.enabled:true}") boolean enabled,
            @Value("${station.overpass.url:https://overpass-api.de/api/interpreter}") String overpassUrl,
            @Value("${station.overpass.fallback-url:https://overpass.kumi.systems/api/interpreter}")
            String fallbackOverpassUrl,
            @Value("${openchargemap.api-key:}") String ocmApiKey,
            @Value("${openchargemap.url:https://api.openchargemap.io/v3/poi/}") String ocmUrl,
            @Value("${station.nominatim.reverse-url:https://nominatim.openstreetmap.org/reverse}")
            String nominatimReverseUrl,
            @Value("${station.nominatim.enabled:false}") boolean nominatimEnabled,
            @Value("${station.verified-india.enabled:true}") boolean verifiedCatalogEnabled,
            @Value("${mappls.client-id:}") String mapplsClientId,
            @Value("${mappls.client-secret:}") String mapplsClientSecret,
            @Value("${mappls.token-url:https://outpost.mapmyindia.com/api/security/oauth/token}")
            String mapplsTokenUrl,
            @Value("${mappls.nearby-url:https://atlas.mappls.com/api/places/nearby/json}")
            String mapplsNearbyUrl,
            @Value("${station.overpass.connect-timeout-ms:1500}") int connectTimeoutMs,
            @Value("${station.overpass.read-timeout-ms:2500}") int readTimeoutMs,
            @Value("${station.overpass.cache-ttl-seconds:600}") long cacheTtlSeconds) {
        this(
                geoSearchService,
                detailStore,
                redisTemplate,
                objectMapper,
                buildDefaultRestClient(connectTimeoutMs, readTimeoutMs),
                enabled,
                overpassUrl,
                fallbackOverpassUrl,
                ocmApiKey,
                ocmUrl,
                nominatimReverseUrl,
                nominatimEnabled,
                verifiedCatalogEnabled,
                mapplsClientId,
                mapplsClientSecret,
                mapplsTokenUrl,
                mapplsNearbyUrl,
                cacheTtlSeconds);
    }

    public GlobalOverpassEvService(
            StationGeoSearchService geoSearchService,
            OsmStationDetailStore detailStore,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            RestClient overpassClient,
            boolean enabled,
            String overpassUrl,
            long cacheTtlSeconds) {
        this(
                geoSearchService,
                detailStore,
                redisTemplate,
                objectMapper,
                overpassClient,
                enabled,
                overpassUrl,
                "https://overpass.kumi.systems/api/interpreter",
                "",
                DEFAULT_OCM_URL,
                DEFAULT_NOMINATIM_URL,
                false,
                cacheTtlSeconds);
    }

    public GlobalOverpassEvService(
            StationGeoSearchService geoSearchService,
            OsmStationDetailStore detailStore,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            RestClient overpassClient,
            boolean enabled,
            String overpassUrl,
            String fallbackOverpassUrl,
            long cacheTtlSeconds) {
        this(
                geoSearchService,
                detailStore,
                redisTemplate,
                objectMapper,
                overpassClient,
                enabled,
                overpassUrl,
                fallbackOverpassUrl,
                "",
                DEFAULT_OCM_URL,
                DEFAULT_NOMINATIM_URL,
                false,
                cacheTtlSeconds);
    }

    public GlobalOverpassEvService(
            StationGeoSearchService geoSearchService,
            OsmStationDetailStore detailStore,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            RestClient overpassClient,
            boolean enabled,
            String overpassUrl,
            String fallbackOverpassUrl,
            String ocmApiKey,
            String ocmUrl,
            String nominatimReverseUrl,
            boolean nominatimEnabled,
            long cacheTtlSeconds) {
        this(
                geoSearchService,
                detailStore,
                redisTemplate,
                objectMapper,
                overpassClient,
                enabled,
                overpassUrl,
                fallbackOverpassUrl,
                ocmApiKey,
                ocmUrl,
                nominatimReverseUrl,
                nominatimEnabled,
                false,
                "",
                "",
                DEFAULT_MAPPLS_TOKEN_URL,
                DEFAULT_MAPPLS_NEARBY_URL,
                cacheTtlSeconds);
    }

    public GlobalOverpassEvService(
            StationGeoSearchService geoSearchService,
            OsmStationDetailStore detailStore,
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            RestClient overpassClient,
            boolean enabled,
            String overpassUrl,
            String fallbackOverpassUrl,
            String ocmApiKey,
            String ocmUrl,
            String nominatimReverseUrl,
            boolean nominatimEnabled,
            boolean verifiedCatalogEnabled,
            String mapplsClientId,
            String mapplsClientSecret,
            String mapplsTokenUrl,
            String mapplsNearbyUrl,
            long cacheTtlSeconds) {
        this.geoSearchService = geoSearchService;
        this.detailStore = detailStore;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.overpassClient = overpassClient;
        this.enabled = enabled;
        this.overpassUrl = overpassUrl;
        this.fallbackOverpassUrl = fallbackOverpassUrl;
        this.ocmApiKey = ocmApiKey != null ? ocmApiKey.trim() : "";
        this.ocmUrl = ocmUrl != null && !ocmUrl.isBlank() ? ocmUrl.trim() : DEFAULT_OCM_URL;
        this.nominatimReverseUrl = nominatimReverseUrl != null && !nominatimReverseUrl.isBlank()
                ? nominatimReverseUrl.trim()
                : DEFAULT_NOMINATIM_URL;
        this.nominatimEnabled = nominatimEnabled;
        this.verifiedCatalogEnabled = verifiedCatalogEnabled;
        this.mapplsClientId = mapplsClientId != null ? mapplsClientId.trim() : "";
        this.mapplsClientSecret = mapplsClientSecret != null ? mapplsClientSecret.trim() : "";
        this.mapplsTokenUrl = mapplsTokenUrl != null && !mapplsTokenUrl.isBlank()
                ? mapplsTokenUrl.trim()
                : DEFAULT_MAPPLS_TOKEN_URL;
        this.mapplsNearbyUrl = mapplsNearbyUrl != null && !mapplsNearbyUrl.isBlank()
                ? mapplsNearbyUrl.trim()
                : DEFAULT_MAPPLS_NEARBY_URL;
        this.cacheTtl = Duration.ofSeconds(Math.max(60L, cacheTtlSeconds));
        this.localOverpassCache = Caffeine.newBuilder()
                .maximumSize(1000)
                .expireAfterWrite(this.cacheTtl)
                .build();
        this.nominatimAddressCache = Caffeine.newBuilder()
                .maximumSize(5000)
                .expireAfterWrite(Duration.ofHours(6))
                .build();
        this.mapplsTokenCache = Caffeine.newBuilder()
                .maximumSize(4)
                .expireAfterWrite(Duration.ofMinutes(45))
                .build();
        this.verifiedIndiaStations = verifiedCatalogEnabled
                ? loadVerifiedIndiaCatalog()
                : List.of();
    }

    private static RestClient buildDefaultRestClient(int connectTimeoutMs, int readTimeoutMs) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(Duration.ofMillis(Math.max(500, connectTimeoutMs)));
        rf.setReadTimeout(Duration.ofMillis(Math.max(1000, readTimeoutMs)));
        return RestClient.builder().requestFactory(rf).build();
    }

    public StationSearchPageDto searchNearby(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size) {
        Station.ConnectorType dbConnector = parseDbConnectorOrNull(connector);
        StationSearchPageDto localPage = geoSearchService.search(
                lat, lng, radiusKm, dbConnector, minPowerKw, minPrice, maxPrice, 0, 50);

        List<StationSearchItemDto> merged = new ArrayList<>();
        if (localPage != null && localPage.items() != null) {
            localPage.items().stream()
                    .filter(item -> item.externalId() == null
                            || !item.externalId().startsWith("SEED-ST-"))
                    .forEach(merged::add);
        }

        if (verifiedCatalogEnabled && !verifiedIndiaStations.isEmpty()) {
            List<StationSearchItemDto> verifiedItems = findVerifiedStationsWithin(lat, lng, radiusKm);
            for (StationSearchItemDto verifiedItem : verifiedItems) {
                if (matchesFilter(verifiedItem, connector, minPowerKw, minPrice, maxPrice)
                        && !isDuplicateLocation(verifiedItem, merged)) {
                    merged.add(verifiedItem);
                }
            }
        }

        if (enabled) {
            List<StationSearchItemDto> osmItems = loadOverpassItemsCached(lat, lng, radiusKm);
            for (StationSearchItemDto osmItem : osmItems) {
                if (matchesFilter(osmItem, connector, minPowerKw, minPrice, maxPrice)
                        && !isDuplicateLocation(osmItem, merged)) {
                    merged.add(osmItem);
                }
            }
        }

        merged.sort(Comparator.comparingDouble(StationSearchItemDto::distanceKm)
                .thenComparingLong(StationSearchItemDto::id));

        int total = merged.size();
        int fromIndex = Math.min(page * size, total);
        int toIndex = Math.min(fromIndex + size, total);
        List<StationSearchItemDto> paged = merged.subList(fromIndex, toIndex);
        int totalPages = total == 0 ? 0 : (int) Math.ceil((double) total / size);
        boolean hasNext = (page + 1) < totalPages;
        List<String> prefixes = localPage != null && localPage.geohashPrefixes() != null
                ? localPage.geohashPrefixes()
                : GeohashUtil.geohashPrefixesForRadius(lat, lng, radiusKm);

        return new StationSearchPageDto(paged, page, size, total, totalPages, hasNext, prefixes);
    }

    public List<StationSearchItemDto> loadOverpassItemsCached(double lat, double lng, double radiusKm) {
        int radiusMeters = clampRadiusMeters(radiusKm);
        double roundedLat = Math.round(lat * 100.0) / 100.0;
        double roundedLng = Math.round(lng * 100.0) / 100.0;
        int roundedRadiusMeters = ((radiusMeters + 499) / 500) * 500;
        String cacheKey = String.format(
                Locale.ROOT, "%.2f:%.2f:%d", roundedLat, roundedLng, roundedRadiusMeters);

        StationSearchPageDto localHit = localOverpassCache.getIfPresent(cacheKey);
        if (localHit != null && localHit.items() != null) {
            localHit.items().forEach(item -> ensureDetailCached(item));
            return recalculateDistances(localHit.items(), lat, lng);
        }

        if (System.currentTimeMillis() >= redisBackoffUntilMs.get()) {
            try {
                String cachedJson = redisTemplate.opsForValue().get(REDIS_OVERPASS_PREFIX + cacheKey);
                if (cachedJson != null && !cachedJson.isBlank()) {
                    StationSearchPageDto redisHit = objectMapper.readValue(cachedJson, StationSearchPageDto.class);
                    localOverpassCache.put(cacheKey, redisHit);
                    if (redisHit.items() != null) {
                        redisHit.items().forEach(this::ensureDetailCached);
                        return recalculateDistances(redisHit.items(), lat, lng);
                    }
                }
            } catch (Exception ex) {
                redisBackoffUntilMs.set(System.currentTimeMillis() + 2_000L);
                log.debug("Redis Overpass cache read fallback: {}", ex.getMessage());
            }
        }

        List<StationSearchItemDto> fresh = fetchCombinedExternalStations(lat, lng, radiusKm, radiusMeters);
        if (!fresh.isEmpty()) {
            StationSearchPageDto snapshot = new StationSearchPageDto(
                    fresh, 0, fresh.size(), fresh.size(), 1, false, List.of());
            localOverpassCache.put(cacheKey, snapshot);
            if (System.currentTimeMillis() >= redisBackoffUntilMs.get()) {
                try {
                    String json = objectMapper.writeValueAsString(snapshot);
                    redisTemplate.opsForValue().set(REDIS_OVERPASS_PREFIX + cacheKey, json, cacheTtl);
                } catch (Exception ex) {
                    redisBackoffUntilMs.set(System.currentTimeMillis() + 2_000L);
                    log.debug("Redis Overpass cache write fallback: {}", ex.getMessage());
                }
            }
        }
        return fresh;
    }

    private List<StationSearchItemDto> fetchCombinedExternalStations(
            double lat, double lng, double radiusKm, int radiusMeters) {
        List<StationSearchItemDto> combined = new ArrayList<>();
        if (ocmApiKey != null && !ocmApiKey.isBlank()) {
            List<StationSearchItemDto> ocmItems = fetchFromOpenChargeMap(lat, lng, radiusKm);
            for (StationSearchItemDto ocmItem : ocmItems) {
                if (!isDuplicateLocation(ocmItem, combined)) {
                    combined.add(ocmItem);
                }
            }
        }
        if (hasMapplsCredentials()) {
            List<StationSearchItemDto> mapplsItems = fetchFromMappls(lat, lng, radiusMeters);
            for (StationSearchItemDto mapplsItem : mapplsItems) {
                if (!isDuplicateLocation(mapplsItem, combined)) {
                    combined.add(mapplsItem);
                }
            }
        }
        List<StationSearchItemDto> overpassItems = fetchFromOverpass(lat, lng, radiusMeters, combined);
        for (StationSearchItemDto osmItem : overpassItems) {
            if (!isDuplicateLocation(osmItem, combined)) {
                combined.add(osmItem);
            }
        }
        return combined;
    }

    private List<VerifiedIndiaStationEntry> loadVerifiedIndiaCatalog() {
        ClassPathResource resource = new ClassPathResource(VERIFIED_STATIONS_RESOURCE);
        if (!resource.exists()) {
            return List.of();
        }
        try (InputStream is = resource.getInputStream()) {
            JsonNode array = objectMapper.readTree(is);
            if (!array.isArray()) {
                return List.of();
            }
            List<VerifiedIndiaStationEntry> loaded = new ArrayList<>();
            int idx = 1;
            for (JsonNode node : array) {
                String extId = textTag(node, "externalId");
                String name = textTag(node, "name");
                String address = textTag(node, "address");
                double sLat = node.path("latitude").asDouble(Double.NaN);
                double sLon = node.path("longitude").asDouble(Double.NaN);
                if (name == null || address == null || Double.isNaN(sLat) || Double.isNaN(sLon)) {
                    continue;
                }
                long stationId = -(VERIFIED_ID_OFFSET + idx);
                String operatorName = firstNonBlank(textTag(node, "operatorName"), "Public EV Network", null);
                String accessType = firstNonBlank(textTag(node, "accessType"), "public", null);
                double price = node.path("pricePerKwh").asDouble(DEFAULT_OSM_PRICE_PER_KWH);
                List<ConnectorSummaryDto> connectors = new ArrayList<>();
                JsonNode connArray = node.path("connectors");
                if (connArray.isArray()) {
                    for (JsonNode c : connArray) {
                        String cType = textTag(c, "connectorType");
                        int cKw = Math.max(1, c.path("maxPowerKw").asInt(22));
                        int cCount = Math.max(1, c.path("chargerCount").asInt(1));
                        if (cType != null) {
                            connectors.add(new ConnectorSummaryDto(cType, cKw, cCount));
                        }
                    }
                }
                if (connectors.isEmpty()) {
                    connectors.add(new ConnectorSummaryDto("TYPE_2", 22, 2));
                }
                loaded.add(new VerifiedIndiaStationEntry(
                        stationId,
                        extId != null ? extId : "VERIFIED-IN-" + idx,
                        name,
                        address,
                        sLat,
                        sLon,
                        operatorName,
                        accessType,
                        price,
                        connectors));
                idx++;
            }
            return loaded;
        } catch (Exception ex) {
            log.warn("Failed to load {}: {}", VERIFIED_STATIONS_RESOURCE, ex.getMessage());
            return List.of();
        }
    }

    private List<StationSearchItemDto> findVerifiedStationsWithin(
            double lat, double lng, double radiusKm) {
        double maxKm = Math.max(1.0, Math.min(50.0, radiusKm));
        Instant now = Instant.now();
        List<StationSearchItemDto> matches = new ArrayList<>();
        for (VerifiedIndiaStationEntry entry : verifiedIndiaStations) {
            double distKm = haversineKm(lat, lng, entry.latitude(), entry.longitude());
            if (distKm > maxKm) {
                continue;
            }
            String geohash = GeohashUtil.encode(entry.latitude(), entry.longitude(), 7);
            TariffDto tariff = new TariffDto(
                    entry.stationId(),
                    null,
                    entry.stationId(),
                    null,
                    BigDecimal.valueOf(entry.pricePerKwh()),
                    BigDecimal.valueOf(2.00),
                    now,
                    null);
            StationSearchItemDto item = new StationSearchItemDto(
                    entry.stationId(),
                    entry.externalId(),
                    entry.name(),
                    entry.address(),
                    geohash,
                    entry.latitude(),
                    entry.longitude(),
                    Math.round(distKm * 1000.0) / 1000.0,
                    buildOperatorCode(entry.operatorName()),
                    entry.operatorName(),
                    Station.ConnectorStatus.AVAILABLE,
                    entry.pricePerKwh(),
                    entry.connectors(),
                    tariff,
                    entry.accessType());
            matches.add(item);
            if (detailStore.get(entry.stationId()).isEmpty()) {
                detailStore.put(buildDetailDto(
                        entry.stationId(), item, entry.connectors(), tariff, now, "VERIFIED-BAY-"));
            }
        }
        return matches;
    }

    private boolean hasMapplsCredentials() {
        return mapplsClientId != null && !mapplsClientId.isBlank()
                && mapplsClientSecret != null && !mapplsClientSecret.isBlank();
    }

    private List<StationSearchItemDto> fetchFromMappls(double lat, double lng, int radiusMeters) {
        String token = fetchMapplsAccessToken();
        if (token == null || token.isBlank()) {
            return List.of();
        }
        int clampedMeters = Math.max(500, Math.min(20_000, radiusMeters));
        String separator = mapplsNearbyUrl.contains("?") ? "&" : "?";
        String requestUrl = String.format(
                Locale.ROOT,
                "%s%skeywords=EV%%20Charging%%20Station&refLocation=%.6f,%.6f&radius=%d",
                mapplsNearbyUrl,
                separator,
                lat,
                lng,
                clampedMeters);
        try {
            String rawJson = overpassClient.get()
                    .uri(requestUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .retrieve()
                    .body(String.class);
            if (rawJson != null && !rawJson.isBlank()) {
                return parseMapplsJson(rawJson, lat, lng);
            }
        } catch (Exception ex) {
            log.warn("Mappls EV lookup failed for ({}, {}): {}", lat, lng, ex.getMessage());
        }
        return List.of();
    }

    private String fetchMapplsAccessToken() {
        String cached = mapplsTokenCache.getIfPresent("token");
        if (cached != null && !cached.isBlank()) {
            return cached;
        }
        String form = "grant_type=client_credentials"
                + "&client_id=" + URLEncoder.encode(mapplsClientId, StandardCharsets.UTF_8)
                + "&client_secret=" + URLEncoder.encode(mapplsClientSecret, StandardCharsets.UTF_8);
        try {
            String body = overpassClient.post()
                    .uri(mapplsTokenUrl)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .body(form)
                    .retrieve()
                    .body(String.class);
            if (body != null && !body.isBlank()) {
                String token = textTag(objectMapper.readTree(body), "access_token");
                if (token != null) {
                    mapplsTokenCache.put("token", token);
                    return token;
                }
            }
        } catch (Exception ex) {
            log.warn("Mappls OAuth token fetch failed: {}", ex.getMessage());
        }
        return null;
    }

    List<StationSearchItemDto> parseMapplsJson(String rawJson, double originLat, double originLng) {
        try {
            JsonNode locations = objectMapper.readTree(rawJson).path("suggestedLocations");
            if (!locations.isArray()) {
                return List.of();
            }
            List<StationSearchItemDto> parsed = new ArrayList<>();
            Instant now = Instant.now();
            int idx = 1;
            for (JsonNode loc : locations) {
                double mLat = loc.path("latitude").asDouble(Double.NaN);
                double mLon = loc.path("longitude").asDouble(Double.NaN);
                if (Double.isNaN(mLat) || Double.isNaN(mLon)) {
                    continue;
                }
                String eLoc = firstNonBlank(textTag(loc, "eLoc"), String.valueOf(idx), null);
                long stationId = -(MAPPLS_ID_OFFSET + Math.abs((long) eLoc.hashCode()));
                String name = firstNonBlank(textTag(loc, "placeName"), "EV Charging Station", null);
                String address = firstNonBlank(
                        textTag(loc, "placeAddress"), "Verified EV Charging Location", null);
                List<ConnectorSummaryDto> connectors = List.of(
                        new ConnectorSummaryDto("CCS2", 50, 2));
                double distKm = haversineKm(originLat, originLng, mLat, mLon);
                TariffDto tariff = new TariffDto(
                        stationId, null, stationId, null,
                        BigDecimal.valueOf(DEFAULT_OSM_PRICE_PER_KWH),
                        BigDecimal.valueOf(2.00), now, null);
                StationSearchItemDto item = new StationSearchItemDto(
                        stationId,
                        "MAPPLS-" + eLoc,
                        name,
                        address,
                        GeohashUtil.encode(mLat, mLon, 7),
                        mLat,
                        mLon,
                        Math.round(distKm * 1000.0) / 1000.0,
                        "MAPPLS_CPO",
                        "Mappls EV Directory",
                        Station.ConnectorStatus.AVAILABLE,
                        DEFAULT_OSM_PRICE_PER_KWH,
                        connectors,
                        tariff,
                        "public");
                parsed.add(item);
                detailStore.put(buildDetailDto(
                        stationId, item, connectors, tariff, now, "MAPPLS-BAY-"));
                idx++;
            }
            return parsed;
        } catch (Exception ex) {
            log.warn("Failed to parse Mappls response: {}", ex.getMessage());
            return List.of();
        }
    }

    private record VerifiedIndiaStationEntry(
            long stationId,
            String externalId,
            String name,
            String address,
            double latitude,
            double longitude,
            String operatorName,
            String accessType,
            double pricePerKwh,
            List<ConnectorSummaryDto> connectors) {
    }

    private List<StationSearchItemDto> fetchFromOpenChargeMap(double lat, double lng, double radiusKm) {
        double clampedKm = Math.max(1.0, Math.min(50.0, radiusKm));
        String distParam = clampedKm == Math.rint(clampedKm)
                ? String.valueOf((long) clampedKm)
                : String.format(Locale.ROOT, "%.1f", clampedKm);
        String separator = ocmUrl.contains("?") ? "&" : "?";
        String requestUrl = String.format(
                Locale.ROOT,
                "%s%soutput=json&latitude=%.6f&longitude=%.6f&distance=%s"
                        + "&distanceunit=KM&maxresults=40&compact=true&verbose=false",
                ocmUrl,
                separator,
                lat,
                lng,
                distParam);
        try {
            String rawJson = overpassClient.get()
                    .uri(requestUrl)
                    .header("X-API-Key", ocmApiKey)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .retrieve()
                    .body(String.class);
            if (rawJson != null && !rawJson.isBlank()) {
                return parseOpenChargeMapJson(rawJson, lat, lng);
            }
        } catch (Exception ex) {
            log.warn("Open Charge Map lookup failed for ({}, {}): {}", lat, lng, ex.getMessage());
        }
        return List.of();
    }

    List<StationSearchItemDto> parseOpenChargeMapJson(String rawJson, double originLat, double originLng) {
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            if (!root.isArray()) {
                return List.of();
            }
            List<StationSearchItemDto> parsed = new ArrayList<>();
            Instant now = Instant.now();

            for (JsonNode poi : root) {
                long ocmId = poi.path("ID").asLong(0L);
                if (ocmId == 0L) {
                    continue;
                }
                JsonNode addressInfo = poi.path("AddressInfo");
                if (!addressInfo.has("Latitude") || !addressInfo.has("Longitude")) {
                    continue;
                }
                double poiLat = addressInfo.path("Latitude").asDouble(Double.NaN);
                double poiLon = addressInfo.path("Longitude").asDouble(Double.NaN);
                if (Double.isNaN(poiLat) || Double.isNaN(poiLon)) {
                    continue;
                }

                long stationId = -(OCM_ID_OFFSET + Math.abs(ocmId));
                String operatorName = firstNonBlank(
                        textTag(poi.path("OperatorInfo"), "Title"),
                        textTag(poi.path("DataProvider"), "Title"),
                        "Public EV Network");
                String rawTitle = textTag(addressInfo, "Title");
                String town = firstNonBlank(
                        textTag(addressInfo, "Town"),
                        textTag(addressInfo, "StateOrProvince"),
                        null);
                String name = firstNonBlank(
                        rawTitle,
                        composeBrandTitle(operatorName, town),
                        "Public EV Charging Station");
                String address = buildOcmAddress(addressInfo, poiLat, poiLon, operatorName);
                String accessType = resolveOcmAccessType(poi);
                Station.ConnectorStatus status = resolveOcmOperationalStatus(poi);
                List<ConnectorSummaryDto> connectors = parseOcmConnections(poi.path("Connections"));
                double distKm = haversineKm(originLat, originLng, poiLat, poiLon);
                String geohash = GeohashUtil.encode(poiLat, poiLon, 7);

                TariffDto tariff = new TariffDto(
                        stationId,
                        null,
                        stationId,
                        null,
                        BigDecimal.valueOf(DEFAULT_OSM_PRICE_PER_KWH),
                        BigDecimal.valueOf(2.00),
                        now,
                        null);

                StationSearchItemDto item = new StationSearchItemDto(
                        stationId,
                        "OCM-" + Math.abs(ocmId),
                        name,
                        address,
                        geohash,
                        poiLat,
                        poiLon,
                        Math.round(distKm * 1000.0) / 1000.0,
                        buildOperatorCode(operatorName),
                        operatorName,
                        status,
                        DEFAULT_OSM_PRICE_PER_KWH,
                        connectors,
                        tariff,
                        accessType);
                parsed.add(item);

                StationDetailDto detailDto = buildDetailDto(
                        stationId, item, connectors, tariff, now, "OCM-BAY-");
                detailStore.put(detailDto);
            }
            return parsed;
        } catch (Exception ex) {
            log.warn("Failed to parse Open Charge Map response: {}", ex.getMessage());
            return List.of();
        }
    }

    private List<StationSearchItemDto> fetchFromOverpass(
            double lat, double lng, int radiusMeters, List<StationSearchItemDto> existingItems) {
        String ql = String.format(
                Locale.ROOT,
                "[out:json][timeout:15];nwr[\"amenity\"=\"charging_station\"](around:%d,%.6f,%.6f);out center 60;",
                radiusMeters,
                lat,
                lng);
        String formBody = "data=" + URLEncoder.encode(ql, StandardCharsets.UTF_8);

        List<String> endpoints = new ArrayList<>();
        if (overpassUrl != null && !overpassUrl.isBlank()) {
            endpoints.add(overpassUrl);
        }
        if (fallbackOverpassUrl != null
                && !fallbackOverpassUrl.isBlank()
                && !fallbackOverpassUrl.equalsIgnoreCase(overpassUrl)) {
            endpoints.add(fallbackOverpassUrl);
        }

        for (String endpoint : endpoints) {
            try {
                String rawJson = overpassClient.post()
                        .uri(endpoint)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .header(HttpHeaders.USER_AGENT, USER_AGENT)
                        .body(formBody)
                        .retrieve()
                        .body(String.class);
                if (rawJson != null && !rawJson.isBlank()) {
                    return parseOverpassJson(rawJson, lat, lng, existingItems);
                }
            } catch (Exception ex) {
                log.warn("Overpass EV lookup failed on {} for ({}, {}): {}",
                        endpoint, lat, lng, ex.getMessage());
            }
        }
        return List.of();
    }

    List<StationSearchItemDto> parseOverpassJson(String rawJson, double originLat, double originLng) {
        return parseOverpassJson(rawJson, originLat, originLng, List.of());
    }

    List<StationSearchItemDto> parseOverpassJson(
            String rawJson, double originLat, double originLng, List<StationSearchItemDto> existingItems) {
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode elements = root.path("elements");
            if (!elements.isArray()) {
                return List.of();
            }

            List<StationSearchItemDto> parsed = new ArrayList<>();
            Instant now = Instant.now();
            int[] reverseBudget = new int[] {MAX_NOMINATIM_LOOKUPS_PER_FETCH};

            for (JsonNode element : elements) {
                long elementId = element.path("id").asLong(0L);
                if (elementId == 0L) {
                    continue;
                }
                double nodeLat;
                double nodeLon;
                if (element.has("lat") && element.has("lon")) {
                    nodeLat = element.path("lat").asDouble();
                    nodeLon = element.path("lon").asDouble();
                } else {
                    JsonNode center = element.path("center");
                    if (!center.has("lat") || !center.has("lon")) {
                        continue;
                    }
                    nodeLat = center.path("lat").asDouble();
                    nodeLon = center.path("lon").asDouble();
                }
                JsonNode tags = element.path("tags");
                String amenity = textTag(tags, "amenity");
                if (!"charging_station".equalsIgnoreCase(amenity)) {
                    continue;
                }
                if (isDuplicateCoordinates(nodeLat, nodeLon, existingItems)
                        || isDuplicateCoordinates(nodeLat, nodeLon, parsed)) {
                    continue;
                }

                long stationId = -Math.abs(elementId);
                String operatorName = firstNonBlank(
                        textTag(tags, "operator"),
                        textTag(tags, "brand"),
                        textTag(tags, "network"),
                        "Public EV Network");
                String localityFallback = firstNonBlank(
                        textTag(tags, "addr:street"),
                        textTag(tags, "addr:suburb"),
                        textTag(tags, "addr:city"));
                String name = firstNonBlank(
                        textTag(tags, "name"),
                        composeBrandTitle(operatorName, localityFallback),
                        localityFallback != null
                                ? "EV Charging Station — " + localityFallback
                                : "Public EV Charging Station");
                String address = resolveOverpassAddress(tags, nodeLat, nodeLon, operatorName, reverseBudget);
                String operatorCode = buildOperatorCode(operatorName);
                String accessType = resolveAccessType(tags);
                Station.ConnectorStatus status = resolveOperationalStatus(tags);
                List<ConnectorSummaryDto> connectors = parseConnectors(tags);
                double distKm = haversineKm(originLat, originLng, nodeLat, nodeLon);
                String geohash = GeohashUtil.encode(nodeLat, nodeLon, 7);

                TariffDto tariff = new TariffDto(
                        stationId,
                        null,
                        stationId,
                        null,
                        BigDecimal.valueOf(DEFAULT_OSM_PRICE_PER_KWH),
                        BigDecimal.valueOf(2.00),
                        now,
                        null);

                StationSearchItemDto searchItem = new StationSearchItemDto(
                        stationId,
                        "OSM-" + Math.abs(elementId),
                        name,
                        address,
                        geohash,
                        nodeLat,
                        nodeLon,
                        Math.round(distKm * 1000.0) / 1000.0,
                        operatorCode,
                        operatorName,
                        status,
                        DEFAULT_OSM_PRICE_PER_KWH,
                        connectors,
                        tariff,
                        accessType);
                parsed.add(searchItem);

                StationDetailDto detailDto = buildDetailDto(
                        stationId, searchItem, connectors, tariff, now, "OSM-BAY-");
                detailStore.put(detailDto);
            }
            return parsed;
        } catch (Exception ex) {
            log.warn("Failed to parse Overpass response: {}", ex.getMessage());
            return List.of();
        }
    }

    private StationDetailDto buildDetailDto(
            long stationId,
            StationSearchItemDto item,
            List<ConnectorSummaryDto> connectors,
            TariffDto tariff,
            Instant now,
            String bayPrefix) {
        List<ChargerDto> chargerDtos = new ArrayList<>();
        int bayIndex = 1;
        Charger.ChargerStatus chargerStatus = item.status() == Station.ConnectorStatus.OUT_OF_SERVICE
                ? Charger.ChargerStatus.OUT_OF_SERVICE
                : Charger.ChargerStatus.AVAILABLE;

        for (ConnectorSummaryDto summary : connectors) {
            int count = Math.max(1, Math.min(summary.chargerCount(), 4));
            for (int i = 0; i < count; i++) {
                long chargerId = stationId * 100L - bayIndex;
                chargerDtos.add(new ChargerDto(
                        chargerId,
                        stationId,
                        bayPrefix + bayIndex,
                        mapSummaryToChargerType(summary.connectorType()),
                        summary.maxPowerKw(),
                        chargerStatus,
                        now));
                bayIndex++;
            }
        }
        return new StationDetailDto(
                stationId,
                item.externalId(),
                item.name(),
                item.address(),
                item.geohash(),
                item.latitude(),
                item.longitude(),
                item.operatorId(),
                null,
                item.operatorName(),
                item.status() != Station.ConnectorStatus.OUT_OF_SERVICE,
                item.status(),
                item.pricePerKwh(),
                chargerDtos,
                connectors,
                tariff,
                now);
    }

    private void ensureDetailCached(StationSearchItemDto item) {
        if (item.id() != null && item.id() < 0 && detailStore.get(item.id()).isEmpty()) {
            String bayPrefix = "OSM-BAY-";
            if (item.externalId() != null) {
                if (item.externalId().startsWith("OCM-")) {
                    bayPrefix = "OCM-BAY-";
                } else if (item.externalId().startsWith("VERIFIED-IN-")) {
                    bayPrefix = "VERIFIED-BAY-";
                } else if (item.externalId().startsWith("MAPPLS-")) {
                    bayPrefix = "MAPPLS-BAY-";
                }
            }
            detailStore.put(buildDetailDto(
                    item.id(),
                    item,
                    item.connectors() != null ? item.connectors() : List.of(),
                    item.activeTariff(),
                    Instant.now(),
                    bayPrefix));
        }
    }

    private List<ConnectorSummaryDto> parseOcmConnections(JsonNode connections) {
        Map<String, Integer> powerByType = new LinkedHashMap<>();
        Map<String, Integer> countByType = new LinkedHashMap<>();
        if (connections != null && connections.isArray()) {
            for (JsonNode conn : connections) {
                JsonNode connTypeNode = conn.path("ConnectionType");
                String title = firstNonBlank(
                        textTag(connTypeNode, "Title"),
                        textTag(connTypeNode, "FormalName"),
                        null);
                int typeId = conn.path("ConnectionTypeID").asInt(
                        connTypeNode.path("ID").asInt(0));
                double powerKwRaw = conn.path("PowerKW").asDouble(0.0);
                String mapped = mapOcmConnectionType(title, typeId, powerKwRaw);
                int kw = powerKwRaw >= 1.0
                        ? (int) Math.round(powerKwRaw)
                        : defaultPowerForConnector(mapped);
                int qty = Math.max(1, conn.path("Quantity").asInt(1));
                powerByType.merge(mapped, kw, Math::max);
                countByType.merge(mapped, qty, Integer::sum);
            }
        }
        if (countByType.isEmpty()) {
            return List.of(new ConnectorSummaryDto("CCS2", 50, 2));
        }
        List<ConnectorSummaryDto> summaries = new ArrayList<>(countByType.size());
        for (Map.Entry<String, Integer> entry : countByType.entrySet()) {
            summaries.add(new ConnectorSummaryDto(
                    entry.getKey(),
                    powerByType.getOrDefault(entry.getKey(), 22),
                    entry.getValue()));
        }
        return summaries;
    }

    private static String mapOcmConnectionType(String title, int connectionTypeId, double powerKw) {
        if (title != null && !title.isBlank()) {
            String lower = title.toLowerCase(Locale.ROOT);
            if (lower.contains("ccs") || lower.contains("combo")) {
                return "CCS2";
            }
            if (lower.contains("chademo")) {
                return "CHADEMO";
            }
            if (lower.contains("nacs") || lower.contains("tesla") || lower.contains("j3400")) {
                return "NACS";
            }
            if (lower.contains("type 2") || lower.contains("mennekes") || lower.contains("type 1")
                    || lower.contains("j1772") || lower.contains("schuko") || lower.contains("bharat")) {
                return "TYPE_2";
            }
        }
        return switch (connectionTypeId) {
            case 32, 33 -> "CCS2";
            case 2 -> "CHADEMO";
            case 8, 27, 30 -> "NACS";
            case 1, 25, 1036 -> "TYPE_2";
            default -> powerKw >= 40.0 ? "CCS2" : "TYPE_2";
        };
    }

    private static String resolveOcmAccessType(JsonNode poi) {
        JsonNode usageNode = poi.path("UsageType");
        String title = textTag(usageNode, "Title");
        if (title != null) {
            String lower = title.toLowerCase(Locale.ROOT);
            if (lower.contains("private") || lower.contains("restricted") || lower.contains("staff")) {
                return "private";
            }
            if (lower.contains("membership") || lower.contains("customer")) {
                return "customers";
            }
        }
        int usageTypeId = poi.path("UsageTypeID").asInt(usageNode.path("ID").asInt(0));
        if (usageTypeId == 2 || usageTypeId == 3 || usageTypeId == 6) {
            return "private";
        }
        if (usageTypeId == 7 || usageTypeId == 4) {
            return "customers";
        }
        return "public";
    }

    private static Station.ConnectorStatus resolveOcmOperationalStatus(JsonNode poi) {
        JsonNode statusNode = poi.path("StatusType");
        if (statusNode.has("IsOperational") && !statusNode.path("IsOperational").asBoolean(true)) {
            return Station.ConnectorStatus.OUT_OF_SERVICE;
        }
        int statusTypeId = poi.path("StatusTypeID").asInt(statusNode.path("ID").asInt(50));
        if (statusTypeId == 30 || statusTypeId == 75 || statusTypeId == 100 || statusTypeId == 150) {
            return Station.ConnectorStatus.OUT_OF_SERVICE;
        }
        return Station.ConnectorStatus.AVAILABLE;
    }

    private String buildOcmAddress(
            JsonNode addressInfo, double lat, double lon, String operatorName) {
        List<String> parts = new ArrayList<>();
        String line1 = textTag(addressInfo, "AddressLine1");
        String town = textTag(addressInfo, "Town");
        String state = textTag(addressInfo, "StateOrProvince");
        String postcode = textTag(addressInfo, "Postcode");
        if (line1 != null) {
            parts.add(line1);
        }
        boolean townAlreadyIncluded = line1 != null && town != null
                && line1.toLowerCase(Locale.ROOT).contains(town.toLowerCase(Locale.ROOT));
        if (town != null && !townAlreadyIncluded) {
            parts.add(town);
        } else if (town == null && state != null) {
            parts.add(state);
        }
        if (postcode != null) {
            parts.add(postcode);
        }
        if (!parts.isEmpty()) {
            return String.join(", ", parts);
        }
        String resolved = nominatimEnabled ? reverseGeocodeNominatim(lat, lon) : null;
        if (resolved != null) {
            return resolved;
        }
        return "Public EV Network".equals(operatorName)
                ? "Verified EV Charging Location"
                : operatorName + " EV Charging Location";
    }

    private List<ConnectorSummaryDto> parseConnectors(JsonNode tags) {
        int fallbackOutputKw = parsePowerKw(
                firstNonBlank(textTag(tags, "maxpower"), textTag(tags, "charging_station:output"), null),
                0);
        int defaultCapacity = Math.max(1, Math.min(12, parseIntOrDefault(textTag(tags, "capacity"), 2)));
        Map<String, Integer> powerByType = new LinkedHashMap<>();
        Map<String, Integer> countByType = new LinkedHashMap<>();

        if (tags != null && tags.isObject()) {
            Iterator<String> fieldNames = tags.fieldNames();
            while (fieldNames.hasNext()) {
                String key = fieldNames.next();
                if (!key.startsWith("socket:") || key.endsWith(":output") || key.endsWith(":current")
                        || key.endsWith(":voltage")) {
                    continue;
                }
                String mapped = mapOsmSocketKey(key);
                if (mapped == null) {
                    continue;
                }
                String countRaw = textTag(tags, key);
                if ("no".equalsIgnoreCase(countRaw) || "0".equals(countRaw)) {
                    continue;
                }
                int count = parseIntOrDefault(countRaw, 1);
                int socketKw = parsePowerKw(
                        textTag(tags, key + ":output"),
                        fallbackOutputKw > 0 ? fallbackOutputKw : defaultPowerForConnector(mapped));
                powerByType.merge(mapped, socketKw, Math::max);
                countByType.merge(mapped, Math.max(1, count), Integer::sum);
            }
        }

        if (countByType.isEmpty()) {
            int inferredKw = fallbackOutputKw > 0 ? fallbackOutputKw : 50;
            String inferredType = inferredKw >= 40 ? "CCS2" : "TYPE_2";
            return List.of(new ConnectorSummaryDto(inferredType, inferredKw, defaultCapacity));
        }

        List<ConnectorSummaryDto> summaries = new ArrayList<>(countByType.size());
        for (Map.Entry<String, Integer> entry : countByType.entrySet()) {
            summaries.add(new ConnectorSummaryDto(
                    entry.getKey(),
                    powerByType.getOrDefault(entry.getKey(), 22),
                    entry.getValue()));
        }
        return summaries;
    }

    private static String mapOsmSocketKey(String key) {
        String suffix = key.substring("socket:".length()).toLowerCase(Locale.ROOT);
        if (suffix.contains("combo") || suffix.contains("ccs")) {
            return "CCS2";
        }
        if (suffix.contains("chademo")) {
            return "CHADEMO";
        }
        if (suffix.contains("nacs") || suffix.contains("tesla")) {
            return "NACS";
        }
        if (suffix.contains("type2") || suffix.contains("schuko") || suffix.contains("type1")
                || suffix.contains("leccs") || suffix.contains("bharat") || suffix.contains("domestic")) {
            return "TYPE_2";
        }
        return null;
    }

    private static Charger.ConnectorType mapSummaryToChargerType(String connector) {
        return switch (connector.toUpperCase(Locale.ROOT)) {
            case "CCS2" -> Charger.ConnectorType.CCS2;
            case "CHADEMO" -> Charger.ConnectorType.CHADEMO;
            case "NACS", "TESLA" -> Charger.ConnectorType.TESLA;
            default -> Charger.ConnectorType.TYPE_2;
        };
    }

    private static int defaultPowerForConnector(String connector) {
        return switch (connector) {
            case "NACS" -> 150;
            case "CCS2" -> 60;
            case "CHADEMO" -> 50;
            default -> 22;
        };
    }

    private static int parsePowerKw(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        Matcher matcher = NUMBER_PATTERN.matcher(raw);
        double maxKw = 0.0;
        while (matcher.find()) {
            try {
                double val = Double.parseDouble(matcher.group(1));
                if (raw.toLowerCase(Locale.ROOT).contains("w")
                        && !raw.toLowerCase(Locale.ROOT).contains("kw")
                        && val >= 1000.0) {
                    val = val / 1000.0;
                }
                if (val > maxKw && val <= 1000.0) {
                    maxKw = val;
                }
            } catch (NumberFormatException ignored) {
                // Ignore malformed tag fragments
            }
        }
        return maxKw >= 1.0 ? (int) Math.round(maxKw) : fallback;
    }

    private static int parseIntOrDefault(String raw, int fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            return Math.max(1, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String resolveAccessType(JsonNode tags) {
        String landuse = textTag(tags, "landuse");
        String building = textTag(tags, "building");
        String residential = textTag(tags, "residential");
        if ("residential".equalsIgnoreCase(landuse)
                || "house".equalsIgnoreCase(building)
                || "apartments".equalsIgnoreCase(building)
                || "yes".equalsIgnoreCase(residential)) {
            return "residential";
        }
        String access = textTag(tags, "access");
        if ("customers".equalsIgnoreCase(access)
                || "private".equalsIgnoreCase(access)
                || "no".equalsIgnoreCase(access)
                || "permissive".equalsIgnoreCase(access)) {
            return access.toLowerCase(Locale.ROOT);
        }
        return "public";
    }

    private static Station.ConnectorStatus resolveOperationalStatus(JsonNode tags) {
        String opStatus = textTag(tags, "operational_status");
        String disused = textTag(tags, "disused");
        if ("broken".equalsIgnoreCase(opStatus)
                || "closed".equalsIgnoreCase(opStatus)
                || "out_of_order".equalsIgnoreCase(opStatus)
                || "yes".equalsIgnoreCase(disused)) {
            return Station.ConnectorStatus.OUT_OF_SERVICE;
        }
        return Station.ConnectorStatus.AVAILABLE;
    }

    private String resolveOverpassAddress(
            JsonNode tags, double lat, double lon, String operatorName, int[] reverseBudget) {
        String full = textTag(tags, "addr:full");
        if (full != null) {
            return full;
        }
        List<String> parts = new ArrayList<>();
        String house = textTag(tags, "addr:housenumber");
        String street = textTag(tags, "addr:street");
        if (house != null && street != null) {
            parts.add(house + " " + street);
        } else if (street != null) {
            parts.add(street);
        }
        String suburb = firstNonBlank(
                textTag(tags, "addr:suburb"),
                textTag(tags, "addr:neighbourhood"),
                textTag(tags, "addr:district"));
        String city = firstNonBlank(textTag(tags, "addr:city"), textTag(tags, "addr:town"), null);
        String state = textTag(tags, "addr:state");
        if (suburb != null) {
            parts.add(suburb);
        }
        if (city != null) {
            parts.add(city);
        }
        if (state != null) {
            parts.add(state);
        }
        if (street == null && nominatimEnabled && reverseBudget[0] > 0) {
            String coordKey = String.format(Locale.ROOT, "%.4f,%.4f", lat, lon);
            String cachedAddr = nominatimAddressCache.getIfPresent(coordKey);
            if (cachedAddr != null && !cachedAddr.isBlank()) {
                return cachedAddr;
            }
            reverseBudget[0]--;
            String geocoded = reverseGeocodeNominatim(lat, lon);
            if (geocoded != null && !geocoded.isBlank()) {
                return geocoded;
            }
        }
        if (!parts.isEmpty()) {
            return String.join(", ", parts);
        }
        return "Public EV Network".equals(operatorName)
                ? "Verified EV Charging Location"
                : operatorName + " EV Charging Location";
    }

    private String reverseGeocodeNominatim(double lat, double lon) {
        String coordKey = String.format(Locale.ROOT, "%.4f,%.4f", lat, lon);
        String cached = nominatimAddressCache.getIfPresent(coordKey);
        if (cached != null) {
            return cached.isBlank() ? null : cached;
        }
        String separator = nominatimReverseUrl.contains("?") ? "&" : "?";
        String url = String.format(
                Locale.ROOT,
                "%s%sformat=jsonv2&lat=%.6f&lon=%.6f",
                nominatimReverseUrl,
                separator,
                lat,
                lon);
        try {
            String raw = overpassClient.get()
                    .uri(url)
                    .header(HttpHeaders.USER_AGENT, USER_AGENT)
                    .retrieve()
                    .body(String.class);
            if (raw != null && !raw.isBlank()) {
                JsonNode root = objectMapper.readTree(raw);
                String formatted = formatNominatimAddress(root);
                if (formatted != null && !formatted.isBlank()) {
                    nominatimAddressCache.put(coordKey, formatted);
                    return formatted;
                }
            }
        } catch (Exception ex) {
            log.debug("Nominatim reverse geocode fallback for ({}, {}): {}", lat, lon, ex.getMessage());
        }
        return null;
    }

    private static String formatNominatimAddress(JsonNode root) {
        if (root == null) {
            return null;
        }
        JsonNode addr = root.path("address");
        if (addr.isObject()) {
            List<String> segments = new ArrayList<>();
            String road = firstNonBlank(
                    textTag(addr, "road"),
                    textTag(addr, "pedestrian"),
                    textTag(addr, "neighbourhood"),
                    null);
            String locality = firstNonBlank(
                    textTag(addr, "suburb"),
                    textTag(addr, "city_district"),
                    textTag(addr, "quarter"),
                    null);
            String city = firstNonBlank(
                    textTag(addr, "city"),
                    textTag(addr, "town"),
                    textTag(addr, "village"),
                    textTag(addr, "county"));
            String postcode = textTag(addr, "postcode");
            if (road != null) {
                segments.add(road);
            }
            if (locality != null) {
                segments.add(locality);
            }
            if (city != null) {
                segments.add(city);
            }
            if (postcode != null) {
                segments.add(postcode);
            }
            if (!segments.isEmpty()) {
                return String.join(", ", segments);
            }
        }
        String displayName = textTag(root, "display_name");
        if (displayName != null) {
            String[] chunks = displayName.split(",");
            List<String> concise = new ArrayList<>();
            for (int i = 0; i < Math.min(4, chunks.length); i++) {
                String trimmed = chunks[i].trim();
                if (!trimmed.isEmpty()) {
                    concise.add(trimmed);
                }
            }
            if (!concise.isEmpty()) {
                return String.join(", ", concise);
            }
        }
        return null;
    }

    private static String composeBrandTitle(String operatorName, String street) {
        if (operatorName == null || "Public EV Network".equals(operatorName)) {
            return null;
        }
        return street != null ? operatorName + " — " + street : operatorName + " Station";
    }

    private static String buildOperatorCode(String operatorName) {
        String cleaned = operatorName.replaceAll("[^A-Za-z0-9]+", "_").toUpperCase(Locale.ROOT);
        cleaned = cleaned.replaceAll("^_+|_+$", "");
        if (cleaned.isEmpty()) {
            return "OSM_PUBLIC";
        }
        return cleaned.length() > 24 ? cleaned.substring(0, 24) : cleaned;
    }

    private static String textTag(JsonNode tags, String key) {
        if (tags == null || !tags.has(key)) {
            return null;
        }
        String val = tags.path(key).asText("").trim();
        return val.isEmpty() ? null : val;
    }

    private static String firstNonBlank(String a, String b, String c) {
        if (a != null && !a.isBlank()) {
            return a;
        }
        if (b != null && !b.isBlank()) {
            return b;
        }
        return c;
    }

    private static String firstNonBlank(String a, String b, String c, String d) {
        String first = firstNonBlank(a, b, c);
        return first != null ? first : d;
    }

    private static Station.ConnectorType parseDbConnectorOrNull(String connector) {
        if (connector == null || connector.isBlank() || "ALL".equalsIgnoreCase(connector)) {
            return null;
        }
        String upper = connector.trim().toUpperCase(Locale.ROOT);
        if ("NACS".equals(upper)) {
            return Station.ConnectorType.TESLA;
        }
        try {
            return Station.ConnectorType.valueOf(upper);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean matchesFilter(
            StationSearchItemDto item,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice) {
        if (minPrice != null && item.pricePerKwh() < minPrice) {
            return false;
        }
        if (maxPrice != null && item.pricePerKwh() > maxPrice) {
            return false;
        }
        if ((connector == null || connector.isBlank() || "ALL".equalsIgnoreCase(connector))
                && (minPowerKw == null || minPowerKw <= 0)) {
            return true;
        }
        String wanted = connector != null ? connector.trim().toUpperCase(Locale.ROOT) : null;
        return item.connectors().stream().anyMatch(c -> {
            boolean connMatch = wanted == null || wanted.isBlank() || "ALL".equals(wanted)
                    || c.connectorType().equalsIgnoreCase(wanted)
                    || ("NACS".equals(wanted) && "TESLA".equalsIgnoreCase(c.connectorType()))
                    || ("TESLA".equals(wanted) && "NACS".equalsIgnoreCase(c.connectorType()));
            boolean powerMatch = minPowerKw == null || c.maxPowerKw() >= minPowerKw;
            return connMatch && powerMatch;
        });
    }

    private static boolean isDuplicateLocation(
            StationSearchItemDto candidate, List<StationSearchItemDto> existing) {
        return isDuplicateCoordinates(candidate.latitude(), candidate.longitude(), existing);
    }

    private static boolean isDuplicateCoordinates(
            double lat, double lon, List<StationSearchItemDto> existing) {
        if (existing == null || existing.isEmpty()) {
            return false;
        }
        for (StationSearchItemDto item : existing) {
            if (haversineKm(lat, lon, item.latitude(), item.longitude()) < 0.05) {
                return true;
            }
        }
        return false;
    }

    private List<StationSearchItemDto> recalculateDistances(
            List<StationSearchItemDto> cached, double lat, double lng) {
        List<StationSearchItemDto> updated = new ArrayList<>(cached.size());
        for (StationSearchItemDto item : cached) {
            double distKm = Math.round(haversineKm(lat, lng, item.latitude(), item.longitude()) * 1000.0) / 1000.0;
            updated.add(new StationSearchItemDto(
                    item.id(),
                    item.externalId(),
                    item.name(),
                    item.address(),
                    item.geohash(),
                    item.latitude(),
                    item.longitude(),
                    distKm,
                    item.operatorId(),
                    item.operatorName(),
                    item.status(),
                    item.pricePerKwh(),
                    item.connectors(),
                    item.activeTariff(),
                    item.accessType() != null ? item.accessType() : "public"));
        }
        return updated;
    }

    public static int clampRadiusMeters(double radiusKm) {
        int raw = (int) Math.round(Math.max(0.5, radiusKm) * 1000.0);
        return Math.min(MAX_RADIUS_METERS, Math.max(MIN_RADIUS_METERS, raw));
    }

    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2.0) * Math.sin(dLat / 2.0)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLon / 2.0) * Math.sin(dLon / 2.0);
        return EARTH_RADIUS_KM * 2.0 * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }
}
