package com.ev.charging.bff.dto;

import com.ev.charging.bff.dto.DownstreamViews.ConnectorSummaryView;
import com.ev.charging.bff.dto.DownstreamViews.InvoiceView;
import com.ev.charging.bff.dto.DownstreamViews.LiveTelemetryView;
import com.ev.charging.bff.dto.DownstreamViews.NotificationView;
import com.ev.charging.bff.dto.DownstreamViews.OperatorHealthView;
import com.ev.charging.bff.dto.DownstreamViews.PayoutView;
import com.ev.charging.bff.dto.DownstreamViews.ReservationView;
import com.ev.charging.bff.dto.DownstreamViews.SessionView;
import com.ev.charging.bff.dto.DownstreamViews.TariffSummaryView;
import com.ev.charging.bff.dto.DownstreamViews.UserProfileView;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * UI-flattened view models returned by BFF endpoints for web and mobile clients.
 */
public final class BffViews {

    private BffViews() {
    }

    public record BffAuthSessionResponse(
            boolean authenticated,
            boolean cookieSession,
            long expiresInSeconds,
            UserProfileView user) {
    }

    public record ExploreStationItem(
            Long id,
            String externalId,
            String name,
            String address,
            String geohash,
            double latitude,
            double longitude,
            double distanceKm,
            String operatorId,
            String operatorName,
            String stationStatus,
            String liveAvailabilityStatus,
            int freeSlots,
            boolean staleAvailability,
            BigDecimal quotedPricePerKwh,
            BigDecimal basePricePerKwh,
            BigDecimal estimatedTotalAmount,
            String currency,
            List<ConnectorSummaryView> connectors,
            TariffSummaryView activeTariff,
            String accessType) {

        public ExploreStationItem(
                Long id,
                String externalId,
                String name,
                String address,
                String geohash,
                double latitude,
                double longitude,
                double distanceKm,
                String operatorId,
                String operatorName,
                String stationStatus,
                String liveAvailabilityStatus,
                int freeSlots,
                boolean staleAvailability,
                BigDecimal quotedPricePerKwh,
                BigDecimal basePricePerKwh,
                BigDecimal estimatedTotalAmount,
                String currency,
                List<ConnectorSummaryView> connectors,
                TariffSummaryView activeTariff) {
            this(
                    id,
                    externalId,
                    name,
                    address,
                    geohash,
                    latitude,
                    longitude,
                    distanceKm,
                    operatorId,
                    operatorName,
                    stationStatus,
                    liveAvailabilityStatus,
                    freeSlots,
                    staleAvailability,
                    quotedPricePerKwh,
                    basePricePerKwh,
                    estimatedTotalAmount,
                    currency,
                    connectors,
                    activeTariff,
                    "public");
        }
    }

    public record ExploreStationsResponse(
            List<ExploreStationItem> items,
            int page,
            int size,
            long totalElements,
            int totalPages,
            boolean hasNext,
            List<String> geohashPrefixes,
            List<String> degradedServices,
            long durationMs,
            String traceId) {
    }

    public record ChargerDetailItem(
            Long id,
            String externalRef,
            String connectorType,
            int powerKw,
            String configuredStatus,
            String liveAvailabilityStatus,
            int freeSlots,
            boolean staleAvailability) {
    }

    public record TariffBreakdownView(
            BigDecimal basePricePerKwh,
            BigDecimal quotedPricePerKwh,
            BigDecimal sessionFee,
            BigDecimal idleFeePerMin,
            int freeIdleMinutes,
            BigDecimal gstRate,
            BigDecimal estimatedTotalAmount,
            String currency,
            String strategyUsed) {
    }

    public record StationDetailsResponse(
            Long id,
            String externalId,
            String name,
            String address,
            String geohash,
            double latitude,
            double longitude,
            String operatorId,
            Long operatorPk,
            String operatorName,
            boolean active,
            String stationStatus,
            List<ChargerDetailItem> chargers,
            List<ConnectorSummaryView> connectors,
            TariffBreakdownView tariffBreakdown,
            List<String> degradedServices,
            long durationMs,
            String traceId,
            Instant createdAt) {
    }

    public record DriverDashboardResponse(
            String userId,
            List<ReservationView> activeOrUpcomingReservations,
            List<ReservationView> recentReservations,
            SessionView activeSession,
            LiveTelemetryView activeSessionTelemetry,
            List<InvoiceView> recentInvoices,
            int unreadNotificationCount,
            List<NotificationView> unreadNotifications,
            List<String> degradedServices,
            long durationMs,
            String traceId) {
    }

    public record DriverHistoryResponse(
            String userId,
            List<SessionView> sessions,
            List<InvoiceView> invoices,
            List<ReservationView> reservations,
            List<String> degradedServices,
            long durationMs,
            String traceId) {
    }

    public record SettlementSummaryView(
            BigDecimal totalPaidAmount,
            BigDecimal pendingAmount,
            int payoutCount,
            String currency,
            List<PayoutView> recentPayouts) {
    }

    public record OperatorDashboardResponse(
            Long operatorId,
            String operatorCode,
            String operatorName,
            List<StationSummaryItem> stations,
            List<OperatorHealthView> chargerCircuitHealth,
            List<SessionView> recentSessions,
            SettlementSummaryView settlementSummary,
            List<String> degradedServices,
            long durationMs,
            String traceId) {
    }

    public record StationSummaryItem(
            Long id,
            String externalId,
            String name,
            String address,
            String status,
            double pricePerKwh,
            List<ConnectorSummaryView> connectors) {
    }

    public record DirectionsStepView(
            String instruction,
            double distanceMeters,
            double durationSeconds,
            String roadName) {
    }

    public record DirectionsResponse(
            List<List<Double>> coordinates,
            double distanceKm,
            double durationMin,
            List<DirectionsStepView> steps,
            String provider,
            boolean estimated) {
    }
}
