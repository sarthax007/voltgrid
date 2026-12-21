package com.ev.charging.bff.client;

import com.ev.charging.bff.config.BffProperties;
import com.ev.charging.bff.dto.DownstreamViews.BatchAvailabilityView;
import com.ev.charging.bff.dto.DownstreamViews.PayoutView;
import com.ev.charging.bff.dto.DownstreamViews.PricingQuoteView;
import com.ev.charging.bff.dto.DownstreamViews.ReservationView;
import com.ev.charging.bff.dto.DownstreamViews.SessionView;
import com.ev.charging.bff.dto.DownstreamViews.StationSearchPageView;
import com.ev.charging.bff.security.BffJwtService.BffPrincipal;
import com.ev.charging.bff.security.BffRequestContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RestClientBffGatewayTest {

    private MockRestServiceServer mockServer;
    private RestClientBffDownstreamGateway gateway;
    private BffRequestContext ctx;

    @BeforeEach
    void setUp() {
        BffProperties props = new BffProperties();
        props.getClients().setStationBaseUrl("http://station-svc");
        props.getClients().setAvailabilityBaseUrl("http://avail-svc");
        props.getClients().setPricingBaseUrl("http://pricing-svc");
        props.getClients().setReservationBaseUrl("http://reservation-svc");
        props.getClients().setSessionBaseUrl("http://session-svc");
        props.getClients().setSettlementBaseUrl("http://settlement-svc");

        RestClient.Builder builder = RestClient.builder();
        RestClientBffDownstreamGateway.bffRestClientTimeoutCustomizer(props).customize(builder);
        mockServer = MockRestServiceServer.bindTo(builder).build();

        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        gateway = new RestClientBffDownstreamGateway(props, builder, mapper);

        BffPrincipal principal = new BffPrincipal("42", "driver@voltgrid.io", "driver42", "DRIVER", "jwt-abc");
        ctx = new BffRequestContext(principal, "jwt-abc", "internal-tok-1", "trace-xyz", "idem-001");
    }

    @Test
    void propagatesHeadersAcrossStationAvailabilityPricingAndMutatingEndpoints() {
        mockServer.expect(requestTo(
                "http://station-svc/v1/stations/search?lat=12.97&lng=77.59&radiusKm=5.0&page=0&size=10"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Trace-Id", "trace-xyz"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jwt-abc"))
                .andExpect(header("X-Internal-Token", "internal-tok-1"))
                .andRespond(withSuccess(
                        "{\"items\":[],\"page\":0,\"size\":10,\"totalElements\":0,\"totalPages\":0,"
                                + "\"hasNext\":false,\"geohashPrefixes\":[]}",
                        MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://avail-svc/availability?chargerIds=10%2C11"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Trace-Id", "trace-xyz"))
                .andRespond(withSuccess(
                        "{\"items\":[{\"chargerId\":\"10\",\"status\":\"AVAILABLE\",\"freeSlots\":2,"
                                + "\"stale\":false}],\"totalRequested\":2,\"knownCount\":1,\"unknownCount\":1}",
                        MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://pricing-svc/pricing/quote"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess(
                        "{\"quoteId\":\"q1\",\"chargerId\":10,\"stationId\":1,\"quotedPricePerKwh\":19.50,"
                                + "\"totalEstimatedAmount\":400.00,\"currency\":\"INR\"}",
                        MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://reservation-svc/reservations"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", "idem-001"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer jwt-abc"))
                .andExpect(header("X-Trace-Id", "trace-xyz"))
                .andRespond(withSuccess(
                        "{\"reservationId\":99,\"chargerId\":10,\"userId\":\"42\",\"status\":\"CONFIRMED\"}",
                        MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://session-svc/sessions/start"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", "idem-001"))
                .andRespond(withSuccess(
                        "{\"sessionId\":501,\"chargerId\":10,\"userId\":\"42\",\"status\":\"ACTIVE\"}",
                        MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://settlement-svc/settlements/payouts?operatorId=7"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        mockServer.expect(requestTo("http://reservation-svc/reservations/99/cancel"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", "idem-001"))
                .andRespond(withSuccess(
                        "{\"reservationId\":99,\"chargerId\":10,\"userId\":\"42\",\"status\":\"CANCELLED\"}",
                        MediaType.APPLICATION_JSON));

        StationSearchPageView search = gateway.searchStations(12.97, 77.59, 5.0, null, null, null, null, 0, 10, ctx);
        assertThat(search.items()).isEmpty();

        BatchAvailabilityView avail = gateway.getBatchAvailability(List.of("10", "11"), ctx);
        assertThat(avail.items()).hasSize(1);

        PricingQuoteView quote = gateway.quotePricing(10L, 1L, new BigDecimal("20.00"), ctx);
        assertThat(quote.quotedPricePerKwh()).isEqualByComparingTo("19.50");

        ReservationView res = gateway.createReservation(Map.of("chargerId", 10L), ctx);
        assertThat(res.reservationId()).isEqualTo(99L);

        SessionView sess = gateway.startSession(Map.of("chargerId", 10L, "idTag", "TAG1"), ctx);
        assertThat(sess.sessionId()).isEqualTo(501L);

        List<PayoutView> payouts = gateway.listOperatorPayouts(7L, ctx);
        assertThat(payouts).isEmpty();

        ReservationView cancelled = gateway.cancelReservation(99L, Map.of("reason", "Change of plan"), ctx);
        assertThat(cancelled.status()).isEqualTo("CANCELLED");

        mockServer.verify();
    }

    @Test
    void translatesDownstreamHttpErrorsToStructuredDownstreamException() {
        mockServer.expect(requestTo("http://reservation-svc/reservations"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withStatus(HttpStatus.CONFLICT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"SLOT_CONFLICT\",\"message\":\"Charger already booked\"}"));

        assertThatThrownBy(() -> gateway.createReservation(Map.of("chargerId", 10L), ctx))
                .isInstanceOf(DownstreamServiceException.class)
                .satisfies(ex -> {
                    DownstreamServiceException dse = (DownstreamServiceException) ex;
                    assertThat(dse.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(dse.getCode()).isEqualTo("SLOT_CONFLICT");
                    assertThat(dse.getMessage()).contains("Charger already booked");
                });
        mockServer.verify();
    }
}
