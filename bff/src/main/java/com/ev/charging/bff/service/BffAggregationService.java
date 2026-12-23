package com.ev.charging.bff.service;

import com.ev.charging.bff.client.BffDownstreamGateway;
import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.dto.BffViews.ChargerDetailItem;
import com.ev.charging.bff.dto.BffViews.DriverDashboardResponse;
import com.ev.charging.bff.dto.BffViews.DriverHistoryResponse;
import com.ev.charging.bff.dto.BffViews.ExploreStationItem;
import com.ev.charging.bff.dto.BffViews.ExploreStationsResponse;
import com.ev.charging.bff.dto.BffViews.OperatorDashboardResponse;
import com.ev.charging.bff.dto.BffViews.SettlementSummaryView;
import com.ev.charging.bff.dto.BffViews.StationDetailsResponse;
import com.ev.charging.bff.dto.BffViews.StationSummaryItem;
import com.ev.charging.bff.dto.BffViews.TariffBreakdownView;
import com.ev.charging.bff.dto.DownstreamViews.BatchAvailabilityView;
import com.ev.charging.bff.dto.DownstreamViews.ChargerAvailabilityView;
import com.ev.charging.bff.dto.DownstreamViews.ChargerView;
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
import com.ev.charging.bff.dto.DownstreamViews.StationSearchItemView;
import com.ev.charging.bff.dto.DownstreamViews.StationSearchPageView;
import com.ev.charging.bff.dto.DownstreamViews.TariffSnapshotView;
import com.ev.charging.bff.security.BffRequestContext;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Coordinates parallel microservice calls with per-service Resilience4j circuit breakers,
 * strict timeouts, and graceful partial degradation for web and mobile UI screens.
 */
@Slf4j
@Service
public class BffAggregationService {

    private static final Set<String> ACTIVE_RESERVATION_STATUSES = Set.of(
            "PENDING", "PENDING_PAYMENT", "CONFIRMED", "IN_PROGRESS", "ACTIVE");
    private static final Set<String> ACTIVE_SESSION_STATUSES = Set.of(
            "INITIATING", "ACTIVE", "STOPPING");

    private final BffDownstreamGateway gateway;
    private final BffProperties properties;
    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final Executor executor;

    public BffAggregationService(
            BffDownstreamGateway gateway,
            BffProperties properties,
            CircuitBreakerRegistry circuitBreakerRegistry,
            @Qualifier("bffAggregationExecutor") Executor executor) {
        this.gateway = gateway;
        this.properties = properties;
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.executor = executor;
    }

    public ExploreStationsResponse exploreStations(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            BigDecimal estimatedKwh,
            BffRequestContext ctx) {
        long startNanos = System.nanoTime();
        BigDecimal kwh = (estimatedKwh != null && estimatedKwh.compareTo(BigDecimal.ZERO) > 0)
                ? estimatedKwh
                : new BigDecimal("20.00");

        StationSearchPageView searchPage = callProtected("station", () -> gateway.searchStations(
                lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size, ctx));
        return enrichSearchPage(searchPage, kwh, page, size, startNanos, ctx);
    }

    public ExploreStationsResponse exploreNearbyStations(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            BigDecimal estimatedKwh,
            BffRequestContext ctx) {
        long startNanos = System.nanoTime();
        BigDecimal kwh = (estimatedKwh != null && estimatedKwh.compareTo(BigDecimal.ZERO) > 0)
                ? estimatedKwh
                : new BigDecimal("20.00");

        StationSearchPageView searchPage = callProtected("station", () -> gateway.searchNearbyStations(
                lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size, ctx));
        return enrichSearchPage(searchPage, kwh, page, size, startNanos, ctx);
    }

    private ExploreStationsResponse enrichSearchPage(
            StationSearchPageView searchPage,
            BigDecimal kwh,
            int page,
            int size,
            long startNanos,
            BffRequestContext ctx) {
        List<StationSearchItemView> stationItems = (searchPage != null && searchPage.items() != null)
                ? searchPage.items()
                : List.of();
        Set<String> degraded = new LinkedHashSet<>();

        if (stationItems.isEmpty()) {
            return new ExploreStationsResponse(
                    List.of(),
                    searchPage != null ? searchPage.page() : page,
                    searchPage != null ? searchPage.size() : size,
                    searchPage != null ? searchPage.totalElements() : 0L,
                    searchPage != null ? searchPage.totalPages() : 0,
                    searchPage != null && searchPage.hasNext(),
                    searchPage != null && searchPage.geohashPrefixes() != null
                            ? searchPage.geohashPrefixes()
                            : List.of(),
                    List.of(),
                    elapsedMs(startNanos),
                    ctx.traceId());
        }

        List<StationSearchItemView> localItems = stationItems.stream()
                .filter(s -> s.id() != null && s.id() > 0)
                .toList();

        CompletableFuture<Map<String, ChargerAvailabilityView>> availabilityFuture = localItems.isEmpty()
                ? CompletableFuture.completedFuture(Map.of())
                : callWithFallback(
                        "availability",
                        () -> {
                            List<String> lookupIds = localItems.stream()
                                    .map(s -> String.valueOf(s.id()))
                                    .toList();
                            BatchAvailabilityView batch = gateway.getBatchAvailability(lookupIds, ctx);
                            Map<String, ChargerAvailabilityView> byId = new LinkedHashMap<>();
                            if (batch != null && batch.items() != null) {
                                for (ChargerAvailabilityView item : batch.items()) {
                                    byId.put(item.chargerId(), item);
                                }
                            }
                            return byId;
                        },
                        Map.of(),
                        degraded);

        Map<Long, CompletableFuture<PricingQuoteView>> quoteFutures = new LinkedHashMap<>();
        for (StationSearchItemView item : localItems) {
            quoteFutures.put(item.id(), callWithFallback(
                    "pricing",
                    () -> gateway.quotePricing(item.id(), item.id(), kwh, ctx),
                    null,
                    degraded));
        }

        Map<String, ChargerAvailabilityView> availabilityById = availabilityFuture.join();
        List<ExploreStationItem> enriched = new ArrayList<>(stationItems.size());

        for (StationSearchItemView st : stationItems) {
            boolean isExternalOsm = st.id() != null && st.id() < 0;
            ChargerAvailabilityView avail = isExternalOsm ? null : availabilityById.get(String.valueOf(st.id()));
            String liveStatus;
            int freeSlots;
            boolean stale;
            if (isExternalOsm) {
                boolean faulted = "OUT_OF_SERVICE".equalsIgnoreCase(st.status())
                        || "MAINTENANCE".equalsIgnoreCase(st.status());
                liveStatus = faulted ? "FAULTED" : "AVAILABLE";
                int baySum = st.connectors() == null ? 2
                        : st.connectors().stream().mapToInt(c -> Math.max(1, c.chargerCount())).sum();
                freeSlots = faulted ? 0 : Math.max(1, baySum);
                stale = false;
            } else {
                liveStatus = avail != null && avail.status() != null ? avail.status() : "UNKNOWN";
                freeSlots = avail != null ? avail.freeSlots() : 0;
                stale = avail == null || avail.stale();
            }

            CompletableFuture<PricingQuoteView> qFuture = quoteFutures.get(st.id());
            PricingQuoteView quote = qFuture != null ? qFuture.join() : null;
            BigDecimal fallbackBase = BigDecimal.valueOf(st.pricePerKwh()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal quotedRate = (quote != null && quote.quotedPricePerKwh() != null)
                    ? quote.quotedPricePerKwh()
                    : fallbackBase;
            BigDecimal baseRate = (quote != null && quote.basePricePerKwh() != null)
                    ? quote.basePricePerKwh()
                    : fallbackBase;
            BigDecimal totalEstimate = (quote != null && quote.totalEstimatedAmount() != null)
                    ? quote.totalEstimatedAmount()
                    : fallbackBase.multiply(kwh).setScale(2, RoundingMode.HALF_UP);
            String currency = (quote != null && quote.currency() != null)
                    ? quote.currency()
                    : (st.activeTariff() != null && st.activeTariff().currency() != null
                            ? st.activeTariff().currency()
                            : "INR");

            enriched.add(new ExploreStationItem(
                    st.id(),
                    st.externalId(),
                    st.name(),
                    st.address(),
                    st.geohash(),
                    st.latitude(),
                    st.longitude(),
                    st.distanceKm(),
                    st.operatorId(),
                    st.operatorName(),
                    st.status(),
                    liveStatus,
                    freeSlots,
                    stale,
                    quotedRate,
                    baseRate,
                    totalEstimate,
                    currency,
                    st.connectors() != null ? st.connectors() : List.of(),
                    st.activeTariff(),
                    st.accessType() != null ? st.accessType() : "public"));
        }

        return new ExploreStationsResponse(
                enriched,
                searchPage.page(),
                searchPage.size(),
                searchPage.totalElements(),
                searchPage.totalPages(),
                searchPage.hasNext(),
                searchPage.geohashPrefixes() != null ? searchPage.geohashPrefixes() : List.of(),
                List.copyOf(degraded),
                elapsedMs(startNanos),
                ctx.traceId());
    }

    public StationDetailsResponse getStationDetails(
            Long stationId,
            BigDecimal estimatedKwh,
            BffRequestContext ctx) {
        long startNanos = System.nanoTime();
        BigDecimal kwh = (estimatedKwh != null && estimatedKwh.compareTo(BigDecimal.ZERO) > 0)
                ? estimatedKwh
                : new BigDecimal("20.00");

        StationDetailView detail = callProtected("station", () -> gateway.getStationDetail(stationId, ctx));
        List<ChargerView> rawChargers = detail.chargers() != null ? detail.chargers() : List.of();
        List<String> chargerIds = rawChargers.isEmpty()
                ? List.of(String.valueOf(stationId))
                : rawChargers.stream().map(c -> String.valueOf(c.id())).toList();
        Long pricingChargerId = rawChargers.isEmpty() ? stationId : rawChargers.get(0).id();

        boolean isExternalOsm = stationId != null && stationId < 0;
        if (isExternalOsm) {
            List<ChargerDetailItem> osmChargers = rawChargers.stream()
                    .map(c -> {
                        boolean faulted = "OUT_OF_SERVICE".equalsIgnoreCase(c.status())
                                || "MAINTENANCE".equalsIgnoreCase(c.status());
                        return new ChargerDetailItem(
                                c.id(),
                                c.externalRef(),
                                c.connectorType(),
                                c.powerKw(),
                                c.status(),
                                faulted ? "FAULTED" : "AVAILABLE",
                                faulted ? 0 : 1,
                                false);
                    })
                    .toList();
            TariffBreakdownView osmTariff = buildTariffBreakdown(detail, null, null, kwh);
            return new StationDetailsResponse(
                    detail.id(),
                    detail.externalId(),
                    detail.name(),
                    detail.address(),
                    detail.geohash(),
                    detail.latitude(),
                    detail.longitude(),
                    detail.operatorId(),
                    detail.operatorPk(),
                    detail.operatorName(),
                    detail.active(),
                    detail.status(),
                    osmChargers,
                    detail.connectors() != null ? detail.connectors() : List.of(),
                    osmTariff,
                    List.of(),
                    elapsedMs(startNanos),
                    ctx.traceId(),
                    detail.createdAt());
        }

        Set<String> degraded = new LinkedHashSet<>();

        CompletableFuture<Map<String, ChargerAvailabilityView>> availabilityFuture = callWithFallback(
                "availability",
                () -> {
                    BatchAvailabilityView batch = gateway.getBatchAvailability(chargerIds, ctx);
                    Map<String, ChargerAvailabilityView> byId = new LinkedHashMap<>();
                    if (batch != null && batch.items() != null) {
                        for (ChargerAvailabilityView item : batch.items()) {
                            byId.put(item.chargerId(), item);
                        }
                    }
                    return byId;
                },
                Map.of(),
                degraded);

        CompletableFuture<TariffSnapshotView> tariffFuture = callWithFallback(
                "pricing",
                () -> gateway.getTariffSnapshot(pricingChargerId, stationId, ctx),
                null,
                degraded);

        CompletableFuture<PricingQuoteView> quoteFuture = callWithFallback(
                "pricing",
                () -> gateway.quotePricing(pricingChargerId, stationId, kwh, ctx),
                null,
                degraded);

        Map<String, ChargerAvailabilityView> availMap = availabilityFuture.join();
        TariffSnapshotView snapshot = tariffFuture.join();
        PricingQuoteView quote = quoteFuture.join();

        List<ChargerDetailItem> chargerItems = rawChargers.stream()
                .map(c -> {
                    ChargerAvailabilityView av = availMap.get(String.valueOf(c.id()));
                    String live = av != null && av.status() != null ? av.status() : "UNKNOWN";
                    int slots = av != null ? av.freeSlots() : 0;
                    boolean stale = av == null || av.stale();
                    return new ChargerDetailItem(
                            c.id(),
                            c.externalRef(),
                            c.connectorType(),
                            c.powerKw(),
                            c.status(),
                            live,
                            slots,
                            stale);
                })
                .toList();

        TariffBreakdownView tariffBreakdown = buildTariffBreakdown(detail, snapshot, quote, kwh);

        return new StationDetailsResponse(
                detail.id(),
                detail.externalId(),
                detail.name(),
                detail.address(),
                detail.geohash(),
                detail.latitude(),
                detail.longitude(),
                detail.operatorId(),
                detail.operatorPk(),
                detail.operatorName(),
                detail.active(),
                detail.status(),
                chargerItems,
                detail.connectors() != null ? detail.connectors() : List.of(),
                tariffBreakdown,
                List.copyOf(degraded),
                elapsedMs(startNanos),
                ctx.traceId(),
                detail.createdAt());
    }

    public DriverDashboardResponse getDriverDashboard(String requestedUserId, BffRequestContext ctx) {
        long startNanos = System.nanoTime();
        String userId = (requestedUserId != null && !requestedUserId.isBlank())
                ? requestedUserId.trim()
                : ctx.principal().userId();
        if (!ctx.principal().hasAnyRole("ADMIN") && !userId.equals(ctx.principal().userId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Drivers can only view their own dashboard");
        }

        Set<String> degraded = new LinkedHashSet<>();

        CompletableFuture<List<ReservationView>> reservationsFuture = callWithFallback(
                "reservation", () -> gateway.listReservationsByUser(userId, ctx), List.of(), degraded);
        CompletableFuture<List<SessionView>> sessionsFuture = callWithFallback(
                "session", () -> gateway.listSessionsByUser(userId, ctx), List.of(), degraded);
        CompletableFuture<List<InvoiceView>> invoicesFuture = callWithFallback(
                "billing", () -> gateway.listInvoicesByUser(userId, ctx), List.of(), degraded);
        CompletableFuture<List<NotificationView>> notificationsFuture = callWithFallback(
                "notification", () -> gateway.listUnreadNotifications(userId, ctx), List.of(), degraded);

        List<ReservationView> allReservations = reservationsFuture.join();
        List<SessionView> allSessions = sessionsFuture.join();
        List<InvoiceView> invoices = invoicesFuture.join();
        List<NotificationView> unreadNotifications = notificationsFuture.join();

        List<ReservationView> activeReservations = allReservations.stream()
                .filter(r -> r.status() != null && ACTIVE_RESERVATION_STATUSES.contains(r.status().toUpperCase()))
                .toList();

        SessionView activeSession = allSessions.stream()
                .filter(s -> s.status() != null && ACTIVE_SESSION_STATUSES.contains(s.status().toUpperCase()))
                .findFirst()
                .orElse(null);

        LiveTelemetryView liveTelemetry = null;
        if (activeSession != null) {
            liveTelemetry = callWithFallback(
                    "session",
                    () -> gateway.getLiveTelemetry(activeSession.sessionId(), ctx),
                    null,
                    degraded)
                    .join();
        }

        return new DriverDashboardResponse(
                userId,
                activeReservations,
                allReservations.stream().limit(10).toList(),
                activeSession,
                liveTelemetry,
                invoices.stream().limit(10).toList(),
                unreadNotifications.size(),
                unreadNotifications.stream().limit(10).toList(),
                List.copyOf(degraded),
                elapsedMs(startNanos),
                ctx.traceId());
    }

    public OperatorDashboardResponse getOperatorDashboard(Long requestedOperatorId, BffRequestContext ctx) {
        long startNanos = System.nanoTime();
        Long operatorId = requestedOperatorId;
        if (operatorId == null) {
            try {
                operatorId = Long.parseLong(ctx.principal().userId());
            } catch (NumberFormatException ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "operatorId query parameter is required");
            }
        }
        final Long targetOpId = operatorId;
        Set<String> degraded = new LinkedHashSet<>();

        CompletableFuture<OperatorProfileView> operatorFuture = callWithFallback(
                "station", () -> gateway.getOperator(targetOpId, ctx), null, degraded);
        CompletableFuture<StationSearchPageView> stationsFuture = callWithFallback(
                "station",
                () -> gateway.searchStations(0.0, 0.0, 20000.0, null, null, null, null, 0, 100, ctx),
                null,
                degraded);
        CompletableFuture<List<OperatorHealthView>> healthFuture = callWithFallback(
                "operatorAdapter", () -> gateway.getOperatorHealth(ctx), List.of(), degraded);
        CompletableFuture<List<PayoutView>> payoutsFuture = callWithFallback(
                "settlement", () -> gateway.listOperatorPayouts(targetOpId, ctx), List.of(), degraded);
        CompletableFuture<List<SessionView>> sessionsFuture = callWithFallback(
                "session", () -> gateway.listRecentSessions(ctx), List.of(), degraded);

        OperatorProfileView operator = operatorFuture.join();
        StationSearchPageView stationPage = stationsFuture.join();
        List<OperatorHealthView> healthList = healthFuture.join();
        List<PayoutView> payouts = payoutsFuture.join();
        List<SessionView> sessions = sessionsFuture.join();

        String opCode = operator != null ? operator.operatorCode() : null;
        String opName = operator != null ? operator.name() : "Operator #" + targetOpId;

        List<StationSummaryItem> opStations = new ArrayList<>();
        if (stationPage != null && stationPage.items() != null) {
            for (StationSearchItemView st : stationPage.items()) {
                boolean matches = st.operatorId() == null
                        || st.operatorId().equals(String.valueOf(targetOpId))
                        || (opCode != null && opCode.equalsIgnoreCase(st.operatorId()));
                if (matches) {
                    opStations.add(new StationSummaryItem(
                            st.id(),
                            st.externalId(),
                            st.name(),
                            st.address(),
                            st.status(),
                            st.pricePerKwh(),
                            st.connectors() != null ? st.connectors() : List.of()));
                }
            }
        }

        List<OperatorHealthView> filteredHealth = (opCode == null || opCode.isBlank())
                ? healthList
                : healthList.stream()
                        .filter(h -> opCode.equalsIgnoreCase(h.operatorCode()))
                        .toList();
        if (filteredHealth.isEmpty() && !healthList.isEmpty()) {
            filteredHealth = healthList;
        }

        List<SessionView> filteredSessions = (opCode == null || opCode.isBlank())
                ? sessions.stream().limit(15).toList()
                : sessions.stream()
                        .filter(s -> s.operatorCode() == null || opCode.equalsIgnoreCase(s.operatorCode()))
                        .limit(15)
                        .toList();

        SettlementSummaryView settlementSummary = summarizeSettlements(payouts);

        return new OperatorDashboardResponse(
                targetOpId,
                opCode,
                opName,
                opStations,
                filteredHealth,
                filteredSessions,
                settlementSummary,
                List.copyOf(degraded),
                elapsedMs(startNanos),
                ctx.traceId());
    }

    public ReservationView createBooking(Map<String, Object> body, BffRequestContext ctx) {
        Map<String, Object> normalized = new LinkedHashMap<>(body);
        if (!ctx.principal().hasAnyRole("ADMIN") || !normalized.containsKey("userId")) {
            normalized.put("userId", ctx.principal().userId());
        }
        return callProtected("reservation", () -> gateway.createReservation(normalized, ctx));
    }

    public SessionView startSession(Map<String, Object> body, BffRequestContext ctx) {
        Map<String, Object> normalized = new LinkedHashMap<>(body);
        if (!ctx.principal().hasAnyRole("ADMIN") || !normalized.containsKey("userId")) {
            normalized.put("userId", ctx.principal().userId());
        }
        return callProtected("session", () -> gateway.startSession(normalized, ctx));
    }

    public SessionView stopSession(Long sessionId, Map<String, Object> body, BffRequestContext ctx) {
        return callProtected("session", () -> gateway.stopSession(sessionId, body, ctx));
    }

    public ReservationView cancelBooking(Long reservationId, Map<String, Object> body, BffRequestContext ctx) {
        return callProtected("reservation", () -> gateway.cancelReservation(reservationId, body, ctx));
    }

    public DriverHistoryResponse getDriverHistory(String requestedUserId, BffRequestContext ctx) {
        long startNanos = System.nanoTime();
        String userId = resolveAllowedUserId(requestedUserId, ctx);
        Set<String> degraded = new LinkedHashSet<>();

        CompletableFuture<List<SessionView>> sessionsFuture = callWithFallback(
                "session", () -> gateway.listSessionsByUser(userId, ctx), List.of(), degraded);
        CompletableFuture<List<InvoiceView>> invoicesFuture = callWithFallback(
                "billing", () -> gateway.listInvoicesByUser(userId, ctx), List.of(), degraded);
        CompletableFuture<List<ReservationView>> reservationsFuture = callWithFallback(
                "reservation", () -> gateway.listReservationsByUser(userId, ctx), List.of(), degraded);

        return new DriverHistoryResponse(
                userId,
                sessionsFuture.join(),
                invoicesFuture.join(),
                reservationsFuture.join(),
                List.copyOf(degraded),
                elapsedMs(startNanos),
                ctx.traceId());
    }

    public byte[] downloadInvoicePdf(Long sessionId, BffRequestContext ctx) {
        InvoiceView invoice = callProtected("billing", () -> gateway.getInvoiceBySession(sessionId, ctx));
        if (invoice != null
                && !ctx.principal().hasAnyRole("ADMIN", "OPERATOR")
                && invoice.userId() != null
                && !invoice.userId().equals(ctx.principal().userId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Access denied for requested invoice");
        }
        return callProtected("billing", () -> gateway.downloadInvoicePdf(sessionId, ctx));
    }

    public List<NotificationView> listNotifications(BffRequestContext ctx) {
        return callProtected("notification", () -> gateway.listNotifications(ctx.principal().userId(), ctx));
    }

    public NotificationView markNotificationRead(Long id, BffRequestContext ctx) {
        NotificationView updated = callProtected("notification", () -> gateway.markNotificationRead(id, ctx));
        if (updated != null
                && !ctx.principal().hasAnyRole("ADMIN")
                && updated.userId() != null
                && !updated.userId().equals(ctx.principal().userId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Access denied for requested notification");
        }
        return updated;
    }

    private String resolveAllowedUserId(String requestedUserId, BffRequestContext ctx) {
        String userId = (requestedUserId != null && !requestedUserId.isBlank())
                ? requestedUserId.trim()
                : ctx.principal().userId();
        if (!ctx.principal().hasAnyRole("ADMIN") && !userId.equals(ctx.principal().userId())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Drivers can only view their own data");
        }
        return userId;
    }

    private TariffBreakdownView buildTariffBreakdown(
            StationDetailView detail,
            TariffSnapshotView snapshot,
            PricingQuoteView quote,
            BigDecimal kwh) {
        BigDecimal detailPrice = BigDecimal.valueOf(detail.pricePerKwh()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal base = firstNonNull(
                quote != null ? quote.basePricePerKwh() : null,
                snapshot != null ? snapshot.basePricePerKwh() : null,
                detailPrice);
        BigDecimal quoted = firstNonNull(
                quote != null ? quote.quotedPricePerKwh() : null,
                snapshot != null ? snapshot.basePricePerKwh() : null,
                detailPrice);
        BigDecimal sessionFee = firstNonNull(
                quote != null ? quote.sessionFee() : null,
                snapshot != null ? snapshot.sessionFee() : null,
                BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        BigDecimal idleFee = firstNonNull(
                quote != null ? quote.idleFeePerMin() : null,
                snapshot != null ? snapshot.idleFeePerMin() : null,
                detail.activeTariff() != null && detail.activeTariff().idleFeePerMin() != null
                        ? BigDecimal.valueOf(detail.activeTariff().idleFeePerMin())
                        : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        int freeIdle = quote != null ? quote.freeIdleMinutes()
                : (snapshot != null ? snapshot.freeIdleMinutes() : 10);
        BigDecimal gstRate = firstNonNull(
                quote != null ? quote.gstRate() : null,
                snapshot != null ? snapshot.gstRate() : null,
                new BigDecimal("0.18"));
        BigDecimal estimatedTotal = (quote != null && quote.totalEstimatedAmount() != null)
                ? quote.totalEstimatedAmount()
                : quoted.multiply(kwh).add(sessionFee).setScale(2, RoundingMode.HALF_UP);
        String currency = (quote != null && quote.currency() != null)
                ? quote.currency()
                : (snapshot != null && snapshot.currency() != null ? snapshot.currency() : "INR");
        String strategy = quote != null && quote.strategyUsed() != null
                ? quote.strategyUsed()
                : "FALLBACK_CATALOG";
        return new TariffBreakdownView(
                base, quoted, sessionFee, idleFee, freeIdle, gstRate, estimatedTotal, currency, strategy);
    }

    private SettlementSummaryView summarizeSettlements(List<PayoutView> payouts) {
        BigDecimal paid = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal pending = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        String currency = "INR";
        for (PayoutView p : payouts) {
            if (p.currency() != null) {
                currency = p.currency();
            }
            BigDecimal amt = p.amount() != null ? p.amount() : BigDecimal.ZERO;
            if ("PAID".equalsIgnoreCase(p.status())) {
                paid = paid.add(amt);
            } else {
                pending = pending.add(amt);
            }
        }
        return new SettlementSummaryView(
                paid.setScale(2, RoundingMode.HALF_UP),
                pending.setScale(2, RoundingMode.HALF_UP),
                payouts.size(),
                currency,
                payouts.stream().limit(10).toList());
    }

    private <T> T callProtected(String cbName, Supplier<T> supplier) {
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(cbName);
        return cb.executeSupplier(supplier);
    }

    private <T> CompletableFuture<T> callWithFallback(
            String cbName,
            Supplier<T> supplier,
            T fallback,
            Set<String> degradedServices) {
        CircuitBreaker cb = circuitBreakerRegistry.circuitBreaker(cbName);
        long timeoutMs = properties.getClients().getAggregationTimeoutMs();
        return CompletableFuture
                .supplyAsync(() -> cb.executeSupplier(supplier), executor)
                .orTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .exceptionally(ex -> {
                    synchronized (degradedServices) {
                        degradedServices.add(cbName);
                    }
                    log.warn("Degraded downstream service={} fallback applied: {}", cbName, ex.getMessage());
                    return fallback;
                });
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... candidates) {
        for (T candidate : candidates) {
            if (candidate != null) {
                return candidate;
            }
        }
        return null;
    }

    private static long elapsedMs(long startNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
    }
}
