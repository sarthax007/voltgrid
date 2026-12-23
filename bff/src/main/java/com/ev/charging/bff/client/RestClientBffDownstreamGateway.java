package com.ev.charging.bff.client;

import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.dto.DownstreamViews.AuthTokenView;
import com.ev.charging.bff.dto.DownstreamViews.BatchAvailabilityView;
import com.ev.charging.bff.dto.DownstreamViews.InvoiceView;
import com.ev.charging.bff.dto.DownstreamViews.LiveTelemetryView;
import com.ev.charging.bff.dto.DownstreamViews.NotificationView;
import com.ev.charging.bff.dto.DownstreamViews.OperatorHealthView;
import com.ev.charging.bff.dto.DownstreamViews.OperatorProfileView;
import com.ev.charging.bff.dto.DownstreamViews.PayoutView;
import com.ev.charging.bff.dto.DownstreamViews.PricingQuoteView;
import com.ev.charging.bff.dto.DownstreamViews.ReservationView;
import com.ev.charging.bff.dto.DownstreamViews.SessionView;
import com.ev.charging.bff.dto.DownstreamViews.StationDetailView;
import com.ev.charging.bff.dto.DownstreamViews.StationSearchPageView;
import com.ev.charging.bff.dto.DownstreamViews.TariffSnapshotView;
import com.ev.charging.bff.dto.DownstreamViews.UserProfileView;
import com.ev.charging.bff.security.BffRequestContext;
import com.ev.charging.shared.model.ErrorBody;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

@Component
public class RestClientBffDownstreamGateway implements BffDownstreamGateway {

    private final RestClient userClient;
    private final RestClient stationClient;
    private final RestClient availabilityClient;
    private final RestClient pricingClient;
    private final RestClient reservationClient;
    private final RestClient sessionClient;
    private final RestClient billingClient;
    private final RestClient notificationClient;
    private final RestClient operatorAdapterClient;
    private final RestClient settlementClient;
    private final ObjectMapper objectMapper;

    public RestClientBffDownstreamGateway(
            BffProperties properties,
            RestClient.Builder builder,
            ObjectMapper objectMapper) {
        BffProperties.Clients c = properties.getClients();
        this.userClient = builder.clone().baseUrl(c.getUserBaseUrl()).build();
        this.stationClient = builder.clone().baseUrl(c.getStationBaseUrl()).build();
        this.availabilityClient = builder.clone().baseUrl(c.getAvailabilityBaseUrl()).build();
        this.pricingClient = builder.clone().baseUrl(c.getPricingBaseUrl()).build();
        this.reservationClient = builder.clone().baseUrl(c.getReservationBaseUrl()).build();
        this.sessionClient = builder.clone().baseUrl(c.getSessionBaseUrl()).build();
        this.billingClient = builder.clone().baseUrl(c.getBillingBaseUrl()).build();
        this.notificationClient = builder.clone().baseUrl(c.getNotificationBaseUrl()).build();
        this.operatorAdapterClient = builder.clone().baseUrl(c.getOperatorAdapterBaseUrl()).build();
        this.settlementClient = builder.clone().baseUrl(c.getSettlementBaseUrl()).build();
        this.objectMapper = objectMapper;
    }

    @Bean
    static RestClientCustomizer bffRestClientTimeoutCustomizer(BffProperties properties) {
        return builder -> {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(properties.getClients().getConnectTimeoutMs());
            rf.setReadTimeout(properties.getClients().getReadTimeoutMs());
            builder.requestFactory(rf);
        };
    }

    @Override
    public AuthTokenView register(Map<String, Object> body, String traceId) {
        return execute("user-service", () -> userClient.post()
                .uri("/v1/auth/register")
                .headers(h -> applyTrace(h, traceId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AuthTokenView.class));
    }

    @Override
    public AuthTokenView login(Map<String, Object> body, String traceId) {
        return execute("user-service", () -> userClient.post()
                .uri("/v1/auth/login")
                .headers(h -> applyTrace(h, traceId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(AuthTokenView.class));
    }

    @Override
    public AuthTokenView authenticateGoogle(
            String email,
            String name,
            String googleSub,
            String role,
            String internalToken,
            String traceId) {
        Map<String, Object> payload = new java.util.HashMap<>();
        payload.put("email", email);
        if (name != null && !name.isBlank()) {
            payload.put("name", name);
        }
        if (googleSub != null && !googleSub.isBlank()) {
            payload.put("googleSub", googleSub);
        }
        if (role != null && !role.isBlank()) {
            payload.put("role", role);
        }
        return execute("user-service", () -> userClient.post()
                .uri("/v1/auth/google")
                .headers(h -> {
                    applyTrace(h, traceId);
                    if (internalToken != null && !internalToken.isBlank()) {
                        h.set("X-Internal-Token", internalToken);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(AuthTokenView.class));
    }

    @Override
    public AuthTokenView refresh(String refreshToken, String traceId) {
        return execute("user-service", () -> userClient.post()
                .uri("/v1/auth/refresh")
                .headers(h -> applyTrace(h, traceId))
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("refreshToken", refreshToken))
                .retrieve()
                .body(AuthTokenView.class));
    }

    @Override
    public UserProfileView getMe(BffRequestContext ctx) {
        return execute("user-service", () -> userClient.get()
                .uri("/v1/auth/me")
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(UserProfileView.class));
    }

    @Override
    public StationSearchPageView searchStations(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            BffRequestContext ctx) {
        String uriStr = buildStationSearchUri(
                "/v1/stations/search", lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size);
        return execute("station-service", () -> stationClient.get()
                .uri(uriStr)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(StationSearchPageView.class));
    }

    @Override
    public StationSearchPageView searchNearbyStations(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            BffRequestContext ctx) {
        String uriStr = buildStationSearchUri(
                "/v1/stations/nearby", lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size);
        return execute("station-service", () -> stationClient.get()
                .uri(uriStr)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(StationSearchPageView.class));
    }

    private String buildStationSearchUri(
            String path,
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromPath(path)
                .queryParam("lat", lat)
                .queryParam("lng", lng)
                .queryParam("radiusKm", radiusKm)
                .queryParam("page", page)
                .queryParam("size", size);
        if (connector != null && !connector.isBlank()) {
            uri.queryParam("connector", connector.trim());
        }
        if (minPowerKw != null) {
            uri.queryParam("minPowerKw", minPowerKw);
        }
        if (minPrice != null) {
            uri.queryParam("minPrice", minPrice);
        }
        if (maxPrice != null) {
            uri.queryParam("maxPrice", maxPrice);
        }
        return uri.toUriString();
    }

    @Override
    public StationDetailView getStationDetail(Long stationId, BffRequestContext ctx) {
        return execute("station-service", () -> stationClient.get()
                .uri("/v1/stations/{stationId}", stationId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(StationDetailView.class));
    }

    @Override
    public OperatorProfileView getOperator(Long operatorId, BffRequestContext ctx) {
        return execute("station-service", () -> stationClient.get()
                .uri("/v1/operators/{operatorId}", operatorId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(OperatorProfileView.class));
    }

    @Override
    public BatchAvailabilityView getBatchAvailability(List<String> chargerIds, BffRequestContext ctx) {
        if (chargerIds == null || chargerIds.isEmpty()) {
            return new BatchAvailabilityView(List.of(), 0, 0, 0);
        }
        String joined = String.join(",", chargerIds);
        return execute("availability-service", () -> availabilityClient.get()
                .uri("/availability?chargerIds={chargerIds}", joined)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(BatchAvailabilityView.class));
    }

    @Override
    public PricingQuoteView quotePricing(
            Long chargerId,
            Long stationId,
            BigDecimal estimatedKwh,
            BffRequestContext ctx) {
        Map<String, Object> body = Map.of(
                "chargerId", chargerId,
                "stationId", stationId,
                "estimatedKwh", estimatedKwh);
        return execute("pricing-service", () -> pricingClient.post()
                .uri("/pricing/quote")
                .headers(h -> applyContextHeaders(h, ctx, false))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(PricingQuoteView.class));
    }

    @Override
    public TariffSnapshotView getTariffSnapshot(Long chargerId, Long stationId, BffRequestContext ctx) {
        UriComponentsBuilder uri = UriComponentsBuilder.fromPath("/pricing/tariffs/{chargerId}");
        if (stationId != null) {
            uri.queryParam("stationId", stationId);
        }
        String built = uri.buildAndExpand(chargerId).toUriString();
        return execute("pricing-service", () -> pricingClient.get()
                .uri(built)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(TariffSnapshotView.class));
    }

    @Override
    public List<ReservationView> listReservationsByUser(String userId, BffRequestContext ctx) {
        List<ReservationView> list = execute("reservation-service", () -> reservationClient.get()
                .uri("/reservations?userId={userId}", userId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public ReservationView createReservation(Map<String, Object> body, BffRequestContext ctx) {
        return execute("reservation-service", () -> reservationClient.post()
                .uri("/reservations")
                .headers(h -> applyContextHeaders(h, ctx, true))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(ReservationView.class));
    }

    @Override
    public ReservationView cancelReservation(Long reservationId, Map<String, Object> body, BffRequestContext ctx) {
        return execute("reservation-service", () -> reservationClient.post()
                .uri("/reservations/{reservationId}/cancel", reservationId)
                .headers(h -> applyContextHeaders(h, ctx, true))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body != null ? body : Map.of())
                .retrieve()
                .body(ReservationView.class));
    }

    @Override
    public List<SessionView> listSessionsByUser(String userId, BffRequestContext ctx) {
        List<SessionView> list = execute("session-service", () -> sessionClient.get()
                .uri("/sessions?userId={userId}", userId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public List<SessionView> listRecentSessions(BffRequestContext ctx) {
        List<SessionView> list = execute("session-service", () -> sessionClient.get()
                .uri("/sessions")
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public LiveTelemetryView getLiveTelemetry(Long sessionId, BffRequestContext ctx) {
        return execute("session-service", () -> sessionClient.get()
                .uri("/sessions/{sessionId}/live", sessionId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(LiveTelemetryView.class));
    }

    @Override
    public SessionView startSession(Map<String, Object> body, BffRequestContext ctx) {
        return execute("session-service", () -> sessionClient.post()
                .uri("/sessions/start")
                .headers(h -> applyContextHeaders(h, ctx, true))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(SessionView.class));
    }

    @Override
    public SessionView stopSession(Long sessionId, Map<String, Object> body, BffRequestContext ctx) {
        return execute("session-service", () -> sessionClient.post()
                .uri("/sessions/{sessionId}/stop", sessionId)
                .headers(h -> applyContextHeaders(h, ctx, true))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body != null ? body : Map.of())
                .retrieve()
                .body(SessionView.class));
    }

    @Override
    public List<InvoiceView> listInvoicesByUser(String userId, BffRequestContext ctx) {
        List<InvoiceView> list = execute("billing-service", () -> billingClient.get()
                .uri("/billing/invoices?userId={userId}", userId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public InvoiceView getInvoiceBySession(Long sessionId, BffRequestContext ctx) {
        return execute("billing-service", () -> billingClient.get()
                .uri("/billing/invoices/{sessionId}", sessionId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(InvoiceView.class));
    }

    @Override
    public byte[] downloadInvoicePdf(Long sessionId, BffRequestContext ctx) {
        return execute("billing-service", () -> billingClient.get()
                .uri("/billing/invoices/{sessionId}/pdf", sessionId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .accept(MediaType.APPLICATION_PDF)
                .retrieve()
                .body(byte[].class));
    }

    @Override
    public List<NotificationView> listNotifications(String userId, BffRequestContext ctx) {
        List<NotificationView> list = execute("notification-service", () -> notificationClient.get()
                .uri("/notifications?userId={userId}", userId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public List<NotificationView> listUnreadNotifications(String userId, BffRequestContext ctx) {
        List<NotificationView> list = execute("notification-service", () -> notificationClient.get()
                .uri("/notifications?userId={userId}&unreadOnly=true", userId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public NotificationView markNotificationRead(Long id, BffRequestContext ctx) {
        return execute("notification-service", () -> notificationClient.post()
                .uri("/notifications/{id}/read", id)
                .headers(h -> applyContextHeaders(h, ctx, true))
                .retrieve()
                .body(NotificationView.class));
    }

    @Override
    public List<OperatorHealthView> getOperatorHealth(BffRequestContext ctx) {
        List<OperatorHealthView> list = execute("operator-adapter-service", () -> operatorAdapterClient.get()
                .uri("/operators/health")
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    @Override
    public List<PayoutView> listOperatorPayouts(Long operatorId, BffRequestContext ctx) {
        List<PayoutView> list = execute("settlement-service", () -> settlementClient.get()
                .uri("/settlements/payouts?operatorId={operatorId}", operatorId)
                .headers(h -> applyContextHeaders(h, ctx, false))
                .retrieve()
                .body(new ParameterizedTypeReference<>() { }));
        return list != null ? list : List.of();
    }

    private void applyTrace(HttpHeaders headers, String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            headers.set("X-Trace-Id", traceId);
        }
    }

    private void applyContextHeaders(HttpHeaders headers, BffRequestContext ctx, boolean includeIdempotency) {
        if (ctx == null) {
            return;
        }
        applyTrace(headers, ctx.traceId());
        if (ctx.bearerToken() != null && !ctx.bearerToken().isBlank()) {
            headers.setBearerAuth(ctx.bearerToken());
        }
        if (ctx.internalToken() != null && !ctx.internalToken().isBlank()) {
            headers.set("X-Internal-Token", ctx.internalToken());
        }
        if (ctx.principal() != null) {
            headers.set("X-User-Id", ctx.principal().userId());
            headers.set("X-User-Role", ctx.principal().role());
        }
        if (includeIdempotency && ctx.idempotencyKey() != null && !ctx.idempotencyKey().isBlank()) {
            headers.set("Idempotency-Key", ctx.idempotencyKey());
        }
    }

    private <T> T execute(String service, Supplier<T> action) {
        try {
            return action.get();
        } catch (RestClientResponseException ex) {
            throw translateHttpError(service, ex);
        } catch (ResourceAccessException ex) {
            throw new DownstreamServiceException(
                    service,
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "DOWNSTREAM_TIMEOUT",
                    service + " is temporarily unavailable or timed out");
        }
    }

    private DownstreamServiceException translateHttpError(String service, RestClientResponseException ex) {
        String code = service.toUpperCase().replace('-', '_') + "_ERROR";
        String message = ex.getStatusText();
        String rawBody = ex.getResponseBodyAsString();
        if (rawBody != null && !rawBody.isBlank()) {
            try {
                ErrorBody parsed = objectMapper.readValue(rawBody, ErrorBody.class);
                if (parsed.getCode() != null && !parsed.getCode().isBlank()) {
                    code = parsed.getCode();
                }
                if (parsed.getMessage() != null && !parsed.getMessage().isBlank()) {
                    message = parsed.getMessage();
                }
            } catch (Exception ignored) {
                if (message == null || message.isBlank()) {
                    message = "Downstream request failed with HTTP " + ex.getStatusCode().value();
                }
            }
        }
        return new DownstreamServiceException(service, ex.getStatusCode(), code, message);
    }
}
