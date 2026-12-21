package com.ev.charging.services.station.kafka;

import com.ev.charging.shared.kafka.OutboxRelaySupport;
import com.ev.charging.shared.kafka.OutboxRelaySupport.RelayBatchOutcome;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls {@code station_schema.outbox_events} and publishes {@code station.updated} events to Kafka.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "voltgrid.kafka.outbox", name = "enabled", havingValue = "true")
public class StationOutboxRelay {

    private final JdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${voltgrid.kafka.outbox.batch-size:50}")
    private int batchSize;

    @Value("${voltgrid.kafka.outbox.send-timeout-ms:1500}")
    private long sendTimeoutMs;

    @Value("${voltgrid.kafka.outbox.base-backoff-ms:200}")
    private long baseBackoffMs;

    @Value("${voltgrid.kafka.outbox.max-backoff-ms:10000}")
    private long maxBackoffMs;

    @Value("${voltgrid.kafka.outbox.max-retries:20}")
    private int maxRetries;

    @Scheduled(
            initialDelayString = "${voltgrid.kafka.outbox.initial-delay-ms:500}",
            fixedDelayString = "${voltgrid.kafka.outbox.poll-ms:500}")
    public void pollAndPublish() {
        relayOnce();
    }

    public RelayBatchOutcome relayOnce() {
        return OutboxRelaySupport.relayPendingBatch(
                jdbcTemplate,
                transactionTemplate,
                kafkaTemplate,
                "station_schema",
                "topic",
                batchSize,
                sendTimeoutMs,
                baseBackoffMs,
                maxBackoffMs,
                maxRetries);
    }
}
