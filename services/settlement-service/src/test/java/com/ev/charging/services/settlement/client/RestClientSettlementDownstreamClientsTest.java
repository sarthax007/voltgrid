package com.ev.charging.services.settlement.client;

import com.ev.charging.services.settlement.config.SettlementProperties;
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

class RestClientSettlementDownstreamClientsTest {

    private MockRestServiceServer mockServer;
    private RestClientSettlementDownstreamClients clients;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        mockServer = MockRestServiceServer.bindTo(builder).build();

        SettlementProperties props = new SettlementProperties();
        props.getClients().setLedgerBaseUrl("http://ledger-svc");
        props.getClients().setPaymentBaseUrl("http://payment-svc");
        props.getClients().setReservationBaseUrl("http://reservation-svc");
        clients = new RestClientSettlementDownstreamClients(props, builder);
    }

    @Test
    void postsPayoutLedgerAndRepairsReservationsCleanly() {
        mockServer.expect(requestTo("http://ledger-svc/ledger/transactions"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        String txnId = clients.postOperatorPayoutLedger(
                "PAYOUT-5", 5L, 7L, new BigDecimal("400.00"), "INR", "trace-settle-c1");
        assertThat(txnId).isEqualTo("PAYOUT-5");
        mockServer.verify();
        mockServer.reset();

        mockServer.expect(requestTo("http://reservation-svc/reservations/44/transition"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

        assertThat(clients.repairReservationToConfirmed(44L, "Captured payment found", "trace-rec-1")).isTrue();
        mockServer.verify();
    }
}
