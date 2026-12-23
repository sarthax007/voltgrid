package com.ev.charging.bff.client;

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

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public interface BffDownstreamGateway {

    AuthTokenView register(Map<String, Object> body, String traceId);

    AuthTokenView login(Map<String, Object> body, String traceId);

    AuthTokenView authenticateGoogle(
            String email,
            String name,
            String googleSub,
            String role,
            String internalToken,
            String traceId);

    AuthTokenView refresh(String refreshToken, String traceId);

    UserProfileView getMe(BffRequestContext ctx);

    StationSearchPageView searchStations(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            BffRequestContext ctx);

    StationSearchPageView searchNearbyStations(
            double lat,
            double lng,
            double radiusKm,
            String connector,
            Integer minPowerKw,
            Double minPrice,
            Double maxPrice,
            int page,
            int size,
            BffRequestContext ctx);

    StationDetailView getStationDetail(Long stationId, BffRequestContext ctx);

    OperatorProfileView getOperator(Long operatorId, BffRequestContext ctx);

    BatchAvailabilityView getBatchAvailability(List<String> chargerIds, BffRequestContext ctx);

    PricingQuoteView quotePricing(
            Long chargerId,
            Long stationId,
            BigDecimal estimatedKwh,
            BffRequestContext ctx);

    TariffSnapshotView getTariffSnapshot(Long chargerId, Long stationId, BffRequestContext ctx);

    List<ReservationView> listReservationsByUser(String userId, BffRequestContext ctx);

    ReservationView createReservation(Map<String, Object> body, BffRequestContext ctx);

    ReservationView cancelReservation(Long reservationId, Map<String, Object> body, BffRequestContext ctx);

    List<SessionView> listSessionsByUser(String userId, BffRequestContext ctx);

    List<SessionView> listRecentSessions(BffRequestContext ctx);

    LiveTelemetryView getLiveTelemetry(Long sessionId, BffRequestContext ctx);

    SessionView startSession(Map<String, Object> body, BffRequestContext ctx);

    SessionView stopSession(Long sessionId, Map<String, Object> body, BffRequestContext ctx);

    List<InvoiceView> listInvoicesByUser(String userId, BffRequestContext ctx);

    InvoiceView getInvoiceBySession(Long sessionId, BffRequestContext ctx);

    byte[] downloadInvoicePdf(Long sessionId, BffRequestContext ctx);

    List<NotificationView> listNotifications(String userId, BffRequestContext ctx);

    List<NotificationView> listUnreadNotifications(String userId, BffRequestContext ctx);

    NotificationView markNotificationRead(Long id, BffRequestContext ctx);

    List<OperatorHealthView> getOperatorHealth(BffRequestContext ctx);

    List<PayoutView> listOperatorPayouts(Long operatorId, BffRequestContext ctx);
}
