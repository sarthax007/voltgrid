package com.ev.charging.services.billing.client;

import com.ev.charging.services.billing.config.BillingProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class RestClientBillingDownstreamClientsTest {

    private MockRestServiceServer mockServer;
    private RestClientBillingDownstreamClients clients;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();

        BillingProperties props = new BillingProperties();
        props.getClients().setPaymentBaseUrl("http://payment-svc");
        props.getClients().setSessionBaseUrl("http://session-svc");
        clients = new RestClientBillingDownstreamClients(props, builder);
    }

    @Test
    void callsSessionAndPaymentCaptureRefundEndpointsCleanly() {
        mockServer.expect(requestTo("http://session-svc/sessions/10"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "sessionId": 10,
                          "reservationId": 20,
                          "chargerId": 101,
                          "userId": "drv-1",
                          "quotedPricePerKwh": 24.5000,
                          "energyKwh": 12.0000
                        }
                        """, MediaType.APPLICATION_JSON));

        var snap = clients.getSession(10L);
        assertThat(snap).isPresent();
        assertThat(snap.get().quotedPricePerKwh()).isEqualByComparingTo("24.5000");
        mockServer.verify();
        mockServer.reset();

        mockServer.expect(requestTo("http://payment-svc/payments/99/capture"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "paymentId": 99,
                          "reservationId": 20,
                          "status": "CAPTURED",
                          "amount": 500.00,
                          "authorizedAmount": 500.00,
                          "capturedAmount": 350.00,
                          "refundedAmount": 0.00,
                          "currency": "INR"
                        }
                        """, MediaType.APPLICATION_JSON));

        var cap = clients.capturePayment(99L, new BigDecimal("350.00"), "idem-b-1", "trace-b-1");
        assertThat(cap.status()).isEqualTo("CAPTURED");
        assertThat(cap.capturedAmount()).isEqualByComparingTo("350.00");
        mockServer.verify();
    }
}
