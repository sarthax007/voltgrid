package com.ev.charging.bff.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Tolerant downstream DTO projections consumed by {@link com.ev.charging.bff.client.BffDownstreamGateway}.
 */
public final class DownstreamViews {

    private DownstreamViews() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AuthTokenView(
            String accessToken,
            String refreshToken,
            String tokenType,
            long expiresInSeconds,
            UserProfileView user) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record UserProfileView(
            Long id,
            String email,
            String username,
            String fullName,
            String phone,
            String role) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ConnectorSummaryView(
            String connectorType,
            int maxPowerKw,
            int chargerCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TariffSummaryView(
            Long id,
            String currency,
            Double pricePerKwh,
            Double idleFeePerMin) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StationSearchItemView(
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
            String status,
            double pricePerKwh,
            List<ConnectorSummaryView> connectors,
            TariffSummaryView activeTariff,
            String accessType) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StationSearchPageView(
            List<StationSearchItemView> items,
            int page,
            int size,
            long totalElements,
            int totalPages,
            boolean hasNext,
            List<String> geohashPrefixes) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChargerView(
            Long id,
            Long stationId,
            String externalRef,
            String connectorType,
            int powerKw,
            String status,
            Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StationDetailView(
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
            String status,
            double pricePerKwh,
            List<ChargerView> chargers,
            List<ConnectorSummaryView> connectors,
            TariffSummaryView activeTariff,
            Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OperatorProfileView(
            Long id,
            String operatorCode,
            String name,
            String supportEmail,
            String status) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChargerAvailabilityView(
            String chargerId,
            String status,
            int freeSlots,
            Instant updatedAt,
            boolean stale) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BatchAvailabilityView(
            List<ChargerAvailabilityView> items,
            int totalRequested,
            int knownCount,
            int unknownCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PricingQuoteView(
            String quoteId,
            Long chargerId,
            Long stationId,
            Long operatorId,
            String strategyUsed,
            BigDecimal basePricePerKwh,
            BigDecimal multiplier,
            boolean surgeCapped,
            BigDecimal quotedPricePerKwh,
            BigDecimal sessionFee,
            BigDecimal idleFeePerMin,
            int freeIdleMinutes,
            BigDecimal gstRate,
            BigDecimal estimatedKwh,
            BigDecimal estimatedEnergyAmount,
            BigDecimal subtotalAmount,
            BigDecimal taxAmount,
            BigDecimal totalEstimatedAmount,
            String currency,
            Instant validUntil) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TariffSnapshotView(
            Long chargerId,
            Long stationId,
            Long operatorId,
            BigDecimal basePricePerKwh,
            BigDecimal sessionFee,
            BigDecimal idleFeePerMin,
            int freeIdleMinutes,
            BigDecimal gstRate,
            String currency,
            String source) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ReservationView(
            Long reservationId,
            String idempotencyKey,
            Long stationId,
            Long chargerId,
            String userId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            String status,
            BigDecimal depositAmount,
            BigDecimal quotedPricePerKwh,
            Long paymentId,
            String paymentStatus,
            BigDecimal refundedAmount,
            Instant expiresAt,
            Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SessionView(
            Long sessionId,
            Long reservationId,
            Long chargerId,
            String userId,
            String operatorCode,
            String externalSessionRef,
            String status,
            Instant startedAt,
            Instant endedAt,
            BigDecimal quotedPricePerKwh,
            BigDecimal energyKwh,
            BigDecimal currentPowerKw,
            BigDecimal peakPowerKw,
            Integer socPercent,
            BigDecimal costSoFar,
            Instant lastMeterAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LiveTelemetryView(
            Long sessionId,
            Long chargerId,
            String status,
            BigDecimal energyKwh,
            BigDecimal currentPowerKw,
            Integer socPercent,
            BigDecimal costSoFar,
            Instant lastMeterAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InvoiceView(
            Long invoiceId,
            String invoiceNumber,
            Long sessionId,
            Long reservationId,
            String userId,
            Long operatorId,
            BigDecimal energyKwh,
            BigDecimal totalAmount,
            BigDecimal operatorNetAmount,
            String currency,
            String settlementStatus,
            Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record NotificationView(
            Long id,
            String userId,
            Long operatorId,
            String channel,
            String templateCode,
            String subject,
            String body,
            String status,
            Instant readAt,
            Instant createdAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OperatorHealthView(
            String operatorCode,
            String protocol,
            String behaviorMode,
            String circuitBreakerState,
            float failureRatePct,
            int bufferedCalls,
            int availableBulkheadCalls,
            int chargerCount) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PayoutView(
            Long payoutId,
            Long operatorId,
            Instant periodStart,
            Instant periodEnd,
            BigDecimal amount,
            String currency,
            String status,
            String ledgerTxnId,
            int sessionCount,
            List<Long> sessionIds,
            Instant createdAt) {
    }
}
