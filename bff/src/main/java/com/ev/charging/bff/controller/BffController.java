package com.ev.charging.bff.controller;

import com.ev.charging.bff.dto.BffViews.DirectionsResponse;
import com.ev.charging.bff.dto.BffViews.DriverDashboardResponse;
import com.ev.charging.bff.dto.BffViews.DriverHistoryResponse;
import com.ev.charging.bff.dto.BffViews.ExploreStationsResponse;
import com.ev.charging.bff.dto.BffViews.OperatorDashboardResponse;
import com.ev.charging.bff.dto.BffViews.StationDetailsResponse;
import com.ev.charging.bff.dto.DownstreamViews.NotificationView;
import com.ev.charging.bff.dto.DownstreamViews.ReservationView;
import com.ev.charging.bff.dto.DownstreamViews.SessionView;
import com.ev.charging.bff.security.BffRequestContext;
import com.ev.charging.bff.security.BffRequestContextResolver;
import com.ev.charging.bff.service.BffAggregationService;
import com.ev.charging.bff.service.BffRoutingService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/bff")
@RequiredArgsConstructor
public class BffController {

    private final BffAggregationService aggregationService;
    private final BffRoutingService routingService;
    private final BffRequestContextResolver contextResolver;

    @GetMapping("/stations/explore")
    public ExploreStationsResponse exploreStations(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "10.0") double radiusKm,
            @RequestParam(required = false) String connector,
            @RequestParam(required = false) Integer minPowerKw,
            @RequestParam(required = false) Double minPrice,
            @RequestParam(required = false) Double maxPrice,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) BigDecimal estimatedKwh,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.resolveOptional(request);
        return aggregationService.exploreStations(
                lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size, estimatedKwh, ctx);
    }

    @GetMapping("/explore")
    public ExploreStationsResponse exploreNearby(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "10.0") double radiusKm,
            @RequestParam(required = false) String connector,
            @RequestParam(required = false) Integer minPowerKw,
            @RequestParam(required = false) Double minPrice,
            @RequestParam(required = false) Double maxPrice,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size,
            @RequestParam(required = false) BigDecimal estimatedKwh,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.resolveOptional(request);
        return aggregationService.exploreNearbyStations(
                lat, lng, radiusKm, connector, minPowerKw, minPrice, maxPrice, page, size, estimatedKwh, ctx);
    }

    @GetMapping("/stations/{stationId}/details")
    public StationDetailsResponse getStationDetails(
            @PathVariable Long stationId,
            @RequestParam(required = false) BigDecimal estimatedKwh,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.resolveOptional(request);
        return aggregationService.getStationDetails(stationId, estimatedKwh, ctx);
    }

    @GetMapping("/directions")
    public DirectionsResponse getDirections(
            @RequestParam double originLat,
            @RequestParam double originLng,
            @RequestParam double destLat,
            @RequestParam double destLng,
            HttpServletRequest request) {
        contextResolver.resolveOptional(request);
        return routingService.getDrivingDirections(originLat, originLng, destLat, destLng);
    }

    @GetMapping("/driver/dashboard")
    public DriverDashboardResponse getDriverDashboard(
            @RequestParam(required = false) String userId,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        return aggregationService.getDriverDashboard(userId, ctx);
    }

    @GetMapping({"/driver/history", "/history"})
    public DriverHistoryResponse getDriverHistory(
            @RequestParam(required = false) String userId,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        return aggregationService.getDriverHistory(userId, ctx);
    }

    @PostMapping({"/bookings", "/reservations"})
    public ResponseEntity<ReservationView> createBooking(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        contextResolver.requireIdempotencyKey(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(aggregationService.createBooking(body, ctx));
    }

    @PostMapping({"/bookings/{reservationId}/cancel", "/reservations/{reservationId}/cancel"})
    public ReservationView cancelBooking(
            @PathVariable Long reservationId,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        contextResolver.requireIdempotencyKey(request);
        return aggregationService.cancelBooking(reservationId, body, ctx);
    }

    @PostMapping("/sessions/start")
    public ResponseEntity<SessionView> startSession(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        contextResolver.requireIdempotencyKey(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(aggregationService.startSession(body, ctx));
    }

    @PostMapping("/sessions/{sessionId}/stop")
    public SessionView stopSession(
            @PathVariable Long sessionId,
            @RequestBody(required = false) Map<String, Object> body,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        contextResolver.requireIdempotencyKey(request);
        return aggregationService.stopSession(sessionId, body, ctx);
    }

    @GetMapping("/invoices/{sessionId}/pdf")
    public ResponseEntity<byte[]> downloadInvoicePdf(
            @PathVariable Long sessionId,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        byte[] pdf = aggregationService.downloadInvoicePdf(sessionId, ctx);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(
                ContentDisposition.attachment().filename("voltgrid-invoice-" + sessionId + ".pdf").build());
        return ResponseEntity.ok().headers(headers).body(pdf);
    }

    @GetMapping("/notifications")
    public List<NotificationView> listNotifications(HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        return aggregationService.listNotifications(ctx);
    }

    @PostMapping("/notifications/{id}/read")
    public NotificationView markNotificationRead(
            @PathVariable Long id,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request);
        contextResolver.requireIdempotencyKey(request);
        return aggregationService.markNotificationRead(id, ctx);
    }

    @GetMapping("/operator/dashboard")
    public OperatorDashboardResponse getOperatorDashboard(
            @RequestParam(required = false) Long operatorId,
            HttpServletRequest request) {
        BffRequestContext ctx = contextResolver.requireAuthenticated(request, "OPERATOR", "ADMIN");
        return aggregationService.getOperatorDashboard(operatorId, ctx);
    }
}
