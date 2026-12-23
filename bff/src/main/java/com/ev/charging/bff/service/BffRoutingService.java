package com.ev.charging.bff.service;

import com.ev.charging.bff.client.DownstreamServiceException;
import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.dto.BffViews.DirectionsResponse;
import com.ev.charging.bff.dto.BffViews.DirectionsStepView;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Proxies driving directions through primary/fallback OSRM servers with 15-minute Caffeine caching.
 */
@Service
public class BffRoutingService {

    private static final Logger LOG = LoggerFactory.getLogger(BffRoutingService.class);

    private final BffProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient routingClient;
    private final Cache<String, DirectionsResponse> routeCache;

    public BffRoutingService(
            BffProperties properties,
            ObjectMapper objectMapper,
            RestClient.Builder builder) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(properties.getRouting().getConnectTimeoutMs());
        rf.setReadTimeout(properties.getRouting().getReadTimeoutMs());
        this.routingClient = builder.clone()
                .requestFactory(rf)
                .defaultHeader(HttpHeaders.USER_AGENT, "VoltGrid/1.0")
                .build();
        this.routeCache = Caffeine.newBuilder()
                .maximumSize(2000L)
                .expireAfterWrite(properties.getRouting().getCacheTtlMinutes(), TimeUnit.MINUTES)
                .build();
    }

    public DirectionsResponse getDrivingDirections(
            double originLat,
            double originLng,
            double destLat,
            double destLng) {
        validateCoord(originLat, -90.0, 90.0, "originLat");
        validateCoord(originLng, -180.0, 180.0, "originLng");
        validateCoord(destLat, -90.0, 90.0, "destLat");
        validateCoord(destLng, -180.0, 180.0, "destLng");

        String cacheKey = String.format(
                Locale.ROOT,
                "%.4f,%.4f->%.4f,%.4f",
                originLat,
                originLng,
                destLat,
                destLng);

        DirectionsResponse cached = routeCache.getIfPresent(cacheKey);
        if (cached != null) {
            return cached;
        }

        DirectionsResponse fetched = queryProvider(
                properties.getRouting().getPrimaryOsrmBaseUrl(),
                "OSRM",
                originLat,
                originLng,
                destLat,
                destLng);
        if (fetched == null) {
            fetched = queryProvider(
                    properties.getRouting().getFallbackOsrmBaseUrl(),
                    "OSM_DE",
                    originLat,
                    originLng,
                    destLat,
                    destLng);
        }

        if (fetched == null) {
            throw new DownstreamServiceException(
                    "routing-service",
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ROUTING_UNAVAILABLE",
                    "External OSRM routing providers unavailable");
        }

        routeCache.put(cacheKey, fetched);
        return fetched;
    }

    private DirectionsResponse queryProvider(
            String baseUrl,
            String providerName,
            double originLat,
            double originLng,
            double destLat,
            double destLng) {
        String normalizedBase = baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1)
                : baseUrl;
        String url = String.format(
                Locale.ROOT,
                "%s/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=full&geometries=geojson&steps=true",
                normalizedBase,
                originLng,
                originLat,
                destLng,
                destLat);
        try {
            String raw = routingClient.get()
                    .uri(url)
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                return null;
            }
            return parseOsrmPayload(raw, providerName);
        } catch (Exception ex) {
            LOG.warn("Routing lookup failed on provider {}: {}", providerName, ex.getMessage());
            return null;
        }
    }

    private DirectionsResponse parseOsrmPayload(String rawJson, String providerName) throws Exception {
        JsonNode root = objectMapper.readTree(rawJson);
        JsonNode routes = root.path("routes");
        if (!routes.isArray() || routes.isEmpty()) {
            return null;
        }
        JsonNode primary = routes.get(0);
        JsonNode rawCoords = primary.path("geometry").path("coordinates");
        if (!rawCoords.isArray() || rawCoords.size() < 2) {
            return null;
        }

        List<List<Double>> coordinates = new ArrayList<>(rawCoords.size());
        for (JsonNode pt : rawCoords) {
            if (pt.isArray() && pt.size() >= 2) {
                coordinates.add(List.of(pt.get(1).asDouble(), pt.get(0).asDouble()));
            }
        }
        if (coordinates.size() < 2) {
            return null;
        }

        List<DirectionsStepView> steps = new ArrayList<>();
        JsonNode legs = primary.path("legs");
        if (legs.isArray()) {
            for (JsonNode leg : legs) {
                JsonNode rawSteps = leg.path("steps");
                if (!rawSteps.isArray()) {
                    continue;
                }
                for (JsonNode step : rawSteps) {
                    String roadName = step.path("name").asText("").trim();
                    JsonNode maneuver = step.path("maneuver");
                    String maneuverType = maneuver.path("type").asText("continue");
                    String modifier = maneuver.path("modifier").asText("");
                    int exitNumber = maneuver.path("exit").asInt(0);
                    String instruction = formatInstruction(maneuverType, modifier, roadName, exitNumber);
                    steps.add(new DirectionsStepView(
                            instruction,
                            step.path("distance").asDouble(0.0),
                            step.path("duration").asDouble(0.0),
                            roadName));
                }
            }
        }

        double distanceKm = primary.path("distance").asDouble(0.0) / 1000.0;
        double durationMin = primary.path("duration").asDouble(0.0) / 60.0;
        return new DirectionsResponse(coordinates, distanceKm, durationMin, steps, providerName, false);
    }

    private static String formatInstruction(
            String maneuverType,
            String modifier,
            String roadName,
            int exitNumber) {
        String type = maneuverType.toLowerCase(Locale.ROOT);
        String mod = (modifier == null || modifier.isBlank()) ? "" : " " + modifier.trim();
        String onto = roadName.isEmpty() ? "" : " onto " + roadName;
        if ("depart".equals(type)) {
            return roadName.isEmpty() ? "Depart from start" : "Head toward " + roadName;
        }
        if ("arrive".equals(type)) {
            return "Arrive at destination";
        }
        if ("roundabout".equals(type) || "rotary".equals(type)) {
            String exitPart = exitNumber > 0 ? " (take exit " + exitNumber + ")" : "";
            return "Enter roundabout" + exitPart + onto;
        }
        if ("turn".equals(type) || "end of road".equals(type) || "fork".equals(type) || "merge".equals(type)) {
            String verb = "fork".equals(type) ? "Keep" : ("merge".equals(type) ? "Merge" : "Turn");
            return verb + mod + onto;
        }
        return "Continue" + (onto.isEmpty() ? mod : onto);
    }

    private static void validateCoord(double value, double min, double max, String field) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    field + " must be between " + min + " and " + max);
        }
    }
}
