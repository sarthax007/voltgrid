package com.ev.charging.services.reservation.client;

import com.ev.charging.services.reservation.client.AvailabilityServiceClient.ChargerLiveAvailability;
import com.ev.charging.services.reservation.client.PaymentServiceClient.PaymentPreAuthResult;
import com.ev.charging.services.reservation.client.PaymentServiceClient.PaymentRefundResult;
import com.ev.charging.services.reservation.client.StationServiceClient.StationChargerValidation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RestClientDownstreamClientsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void stationAndAvailabilityClientsParseResponsesAndHandleErrors() {
        RestClient.Builder stationBuilder = RestClient.builder().baseUrl("http://station-svc");
        MockRestServiceServer stationServer = MockRestServiceServer.bindTo(stationBuilder).build();
        HttpStationServiceClient stationClient = new HttpStationServiceClient(stationBuilder.build());

        stationServer.expect(requestTo("http://station-svc/v1/stations/11"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "id": 11,
                          "active": true,
                          "pricePerKwh": 18.0,
                          "chargers": [{"id": 101, "status": "AVAILABLE"}],
                          "activeTariff": {"id": 5, "basePricePerKwh": 16.50}
                        }
                        """, MediaType.APPLICATION_JSON));

        StationChargerValidation valid = stationClient.validateAndQuote(11L, 101L);
        assertThat(valid.stationActive()).isTrue();
        assertThat(valid.pricePerKwh()).isEqualByComparingTo("16.50");
        stationServer.verify();

        stationServer.reset();
        stationServer.expect(requestTo("http://station-svc/v1/stations/12"))
                .andRespond(withSuccess("""
                        {"id": 12, "active": false, "pricePerKwh": 18.0, "chargers": []}
                        """, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> stationClient.validateAndQuote(12L, 101L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");

        RestClient.Builder availBuilder = RestClient.builder().baseUrl("http://avail-svc");
        MockRestServiceServer availServer = MockRestServiceServer.bindTo(availBuilder).build();
        HttpAvailabilityServiceClient availClient = new HttpAvailabilityServiceClient(availBuilder.build());

        availServer.expect(requestTo("http://avail-svc/availability/101"))
                .andRespond(withSuccess("""
                        {"chargerId":"101","status":"AVAILABLE","freeSlots":2,"stale":false}
                        """, MediaType.APPLICATION_JSON));
        ChargerLiveAvailability live = availClient.getChargerAvailability(101L);
        assertThat(live.status()).isEqualTo("AVAILABLE");
        assertThat(live.freeSlots()).isEqualTo(2);
    }

    @Test
    void paymentClientHandlesApprovedDeclinedTimeoutAndRefund() {
        RestClient.Builder payBuilder = RestClient.builder().baseUrl("http://pay-svc");
        MockRestServiceServer payServer = MockRestServiceServer.bindTo(payBuilder).build();
        HttpPaymentServiceClient payClient = new HttpPaymentServiceClient(payBuilder.build(), objectMapper);

        payServer.expect(requestTo("http://pay-svc/payments/preauth"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Idempotency-Key", "k-ok"))
                .andRespond(withStatus(HttpStatus.CREATED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"paymentId\":501,\"status\":\"AUTHORIZED\",\"refundedAmount\":0.0}"));
        PaymentPreAuthResult ok = payClient.preAuthorize(
                "k-ok", 1L, "u1", new BigDecimal("100.00"), "INR", "tok", "tr1");
        assertThat(ok.approved()).isTrue();
        assertThat(ok.paymentId()).isEqualTo(501L);
        payServer.verify();
        payServer.reset();

        payServer.expect(requestTo("http://pay-svc/payments/preauth"))
                .andExpect(header("Idempotency-Key", "k-fail"))
                .andRespond(withStatus(HttpStatus.PAYMENT_REQUIRED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"paymentId\":502,\"status\":\"FAILED\",\"failureReason\":\"Declined\"}"));
        PaymentPreAuthResult declined = payClient.preAuthorize(
                "k-fail", 2L, "u1", new BigDecimal("100.00"), "INR", "tok", "tr2");
        assertThat(declined.approved()).isFalse();
        assertThat(declined.timedOut()).isFalse();
        payServer.verify();
        payServer.reset();

        payServer.expect(requestTo("http://pay-svc/payments/preauth"))
                .andExpect(header("Idempotency-Key", "k-to"))
                .andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"paymentId\":503,\"status\":\"FAILED\",\"failureReason\":\"Timeout\"}"));
        PaymentPreAuthResult timedOut = payClient.preAuthorize(
                "k-to", 3L, "u1", new BigDecimal("100.00"), "INR", "tok", "tr3");
        assertThat(timedOut.approved()).isFalse();
        assertThat(timedOut.timedOut()).isTrue();
        payServer.verify();
        payServer.reset();

        payServer.expect(requestTo("http://pay-svc/payments/501/capture"))
                .andExpect(header("Idempotency-Key", "cap-1"))
                .andRespond(withSuccess("{\"paymentId\":501,\"status\":\"CAPTURED\",\"refundedAmount\":0.0}",
                        MediaType.APPLICATION_JSON));
        payServer.expect(requestTo("http://pay-svc/payments/501/refund"))
                .andExpect(header("Idempotency-Key", "ref-1"))
                .andRespond(withSuccess("{\"paymentId\":501,\"status\":\"REFUNDED\",\"refundedAmount\":50.0}",
                        MediaType.APPLICATION_JSON));
        PaymentRefundResult refund = payClient.refundDeposit(
                "cap-1", "ref-1", 501L, "AUTHORIZED",
                new BigDecimal("100.00"), new BigDecimal("50.00"), "After cutoff", "tr4");
        assertThat(refund.succeeded()).isTrue();
        assertThat(refund.paymentStatus()).isEqualTo("REFUNDED");
        assertThat(refund.refundedAmount()).isEqualByComparingTo("50.00");
        payServer.verify();
    }
}
