package com.ev.charging.services.reservation.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Configures {@link RestClient} instances with bounded timeouts for downstream service calls.
 */
@Configuration
@EnableConfigurationProperties(ReservationProperties.class)
public class ReservationClientsConfig {

    @Bean
    public RestClient.Builder reservationRestClientBuilder(ReservationProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.getClients().getConnectTimeoutMs()))
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofMillis(properties.getClients().getReadTimeoutMs()));
        return RestClient.builder().requestFactory(requestFactory);
    }

    @Bean
    public RestClient stationRestClient(RestClient.Builder builder, ReservationProperties properties) {
        return builder.clone().baseUrl(properties.getClients().getStationBaseUrl()).build();
    }

    @Bean
    public RestClient availabilityRestClient(RestClient.Builder builder, ReservationProperties properties) {
        return builder.clone().baseUrl(properties.getClients().getAvailabilityBaseUrl()).build();
    }

    @Bean
    public RestClient paymentRestClient(RestClient.Builder builder, ReservationProperties properties) {
        return builder.clone().baseUrl(properties.getClients().getPaymentBaseUrl()).build();
    }
}
