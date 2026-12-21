package com.ev.charging.services.session.client;

import com.ev.charging.services.session.config.SessionProperties;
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

class RestClientSessionDownstreamClientsTest {

    private MockRestServiceServer mockServer;
    private RestClientSessionDownstreamClients clients;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();

        SessionProperties props = new SessionProperties();
        props.getClients().setReservationBaseUrl("http://reservation-svc");
        props.getClients().setOperatorAdapterBaseUrl("http://operator-svc");
        clients = new RestClientSessionDownstreamClients(props, builder);
    }

    @Test
    void callsReservationAndOperatorAdapterEndpointsCleanly() {
        mockServer.expect(requestTo("http://reservation-svc/reservations/42"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {
                          "reservationId": 42,
                          "chargerId": 101,
                          "userId": "driver-9",
                          "startTime": "2026-12-21T10:00:00",
                          "endTime": "2026-12-21T12:00:00",
                          "status": "CONFIRMED",
                          "quotedPricePerKwh": 19.5000
                        }
                        """, MediaType.APPLICATION_JSON));

        var res = clients.getReservation(42L);
        assertThat(res.reservationId()).isEqualTo(42L);
        assertThat(res.quotedPricePerKwh()).isEqualByComparingTo(new BigDecimal("19.5000"));
        mockServer.verify();
        mockServer.reset();

        mockServer.expect(requestTo("http://operator-svc/operators/sessions/start"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("""
                        {
                          "accepted": true,
                          "fallback": false,
                          "operatorCode": "OCPP_SIM_A",
                          "operatorSessionRef": "OCPP_SIM_A-TX-7",
                          "normalizedStatus": "CHARGING",
                          "message": "Accepted"
                        }
                        """, MediaType.APPLICATION_JSON));

        var startOutcome = clients.startOperatorSession(7L, 101L, "OCPP_SIM_A", "TAG-1", "trace-c-1");
        assertThat(startOutcome.accepted()).isTrue();
        assertThat(startOutcome.operatorSessionRef()).isEqualTo("OCPP_SIM_A-TX-7");
        mockServer.verify();
    }
}
