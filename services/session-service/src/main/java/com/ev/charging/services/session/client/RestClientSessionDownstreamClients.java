package com.ev.charging.services.session.client;

import com.ev.charging.services.session.config.SessionProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.web.client.RestClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.HashMap;
import java.util.Map;

@Slf4j
@Component
public class RestClientSessionDownstreamClients implements SessionDownstreamClients {

    private final RestClient reservationClient;
    private final RestClient operatorAdapterClient;

    public RestClientSessionDownstreamClients(SessionProperties properties, RestClient.Builder builder) {
        this.reservationClient = builder
                .clone()
                .baseUrl(properties.getClients().getReservationBaseUrl())
                .build();
        this.operatorAdapterClient = builder
                .clone()
                .baseUrl(properties.getClients().getOperatorAdapterBaseUrl())
                .build();
    }

    @Bean
    static RestClientCustomizer sessionRestClientTimeoutCustomizer(SessionProperties properties) {
        return builder -> {
            SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
            rf.setConnectTimeout(properties.getClients().getConnectTimeoutMs());
            rf.setReadTimeout(properties.getClients().getReadTimeoutMs());
            builder.requestFactory(rf);
        };
    }

    @Override
    public ReservationSnapshot getReservation(Long reservationId) {
        return reservationClient.get()
                .uri("/reservations/{id}", reservationId)
                .retrieve()
                .body(ReservationSnapshot.class);
    }

    @Override
    public void markReservationInProgress(Long reservationId, Long sessionId, String traceId) {
        Map<String, Object> body = Map.of(
                "targetStatus", "IN_PROGRESS",
                "reason", "Charging session " + sessionId + " initiating",
                "actor", "session-service");
        reservationClient.post()
                .uri("/reservations/{id}/transition", reservationId)
                .header("Idempotency-Key", "session-in-progress-" + reservationId + "-" + sessionId)
                .header("X-Trace-Id", traceId != null ? traceId : "")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .toBodilessEntity();
    }

    @Override
    public void markReservationCompleted(Long reservationId, Long sessionId, String traceId) {
        try {
            Map<String, Object> body = Map.of(
                    "targetStatus", "COMPLETED",
                    "reason", "Charging session " + sessionId + " completed",
                    "actor", "session-service");
            reservationClient.post()
                    .uri("/reservations/{id}/transition", reservationId)
                    .header("Idempotency-Key", "session-completed-" + reservationId + "-" + sessionId)
                    .header("X-Trace-Id", traceId != null ? traceId : "")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ex) {
            log.warn("Non-fatal failure marking reservation={} COMPLETED for session={}: {}",
                    reservationId, sessionId, ex.getMessage());
        }
    }

    @Override
    public OperatorStartOutcome startOperatorSession(
            Long sessionId,
            Long chargerId,
            String operatorCode,
            String idTag,
            String traceId) {
        Map<String, Object> body = new HashMap<>();
        body.put("sessionId", sessionId);
        body.put("chargerId", String.valueOf(chargerId));
        if (operatorCode != null && !operatorCode.isBlank()) {
            body.put("operatorCode", operatorCode);
        }
        body.put("idTag", idTag);
        body.put("traceId", traceId != null ? traceId : "");

        return operatorAdapterClient.post()
                .uri("/operators/sessions/start")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(OperatorStartOutcome.class);
    }

    @Override
    public OperatorStopOutcome stopOperatorSession(
            Long sessionId,
            Long chargerId,
            String operatorCode,
            String operatorSessionRef,
            String traceId) {
        Map<String, Object> body = new HashMap<>();
        body.put("sessionId", sessionId);
        body.put("chargerId", String.valueOf(chargerId));
        if (operatorCode != null && !operatorCode.isBlank()) {
            body.put("operatorCode", operatorCode);
        }
        if (operatorSessionRef != null && !operatorSessionRef.isBlank()) {
            body.put("operatorSessionRef", operatorSessionRef);
        }
        body.put("traceId", traceId != null ? traceId : "");

        return operatorAdapterClient.post()
                .uri("/operators/sessions/stop")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(OperatorStopOutcome.class);
    }

    @Override
    public OperatorChargerStatus getOperatorChargerStatus(Long chargerId, String operatorCode, String traceId) {
        return operatorAdapterClient.get()
                .uri(uriBuilder -> {
                    uriBuilder.path("/operators/chargers/{chargerId}/status");
                    if (operatorCode != null && !operatorCode.isBlank()) {
                        uriBuilder.queryParam("operatorCode", operatorCode);
                    }
                    if (traceId != null && !traceId.isBlank()) {
                        uriBuilder.queryParam("traceId", traceId);
                    }
                    return uriBuilder.build(String.valueOf(chargerId));
                })
                .retrieve()
                .body(OperatorChargerStatus.class);
    }
}
