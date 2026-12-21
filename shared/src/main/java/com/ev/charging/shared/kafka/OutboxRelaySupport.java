package com.ev.charging.shared.kafka;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Reusable transactional outbox poller using {@code SELECT ... FOR UPDATE SKIP LOCKED},
 * synchronous Kafka broker acknowledgment, and exponential backoff retry.
 */
public final class OutboxRelaySupport {

    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelaySupport.class);

    private OutboxRelaySupport() {
    }

    public static RelayBatchOutcome relayPendingBatch(
            JdbcTemplate jdbcTemplate,
            TransactionTemplate transactionTemplate,
            KafkaTemplate<String, String> kafkaTemplate,
            String schema,
            String topicColumn,
            int batchSize,
            long sendTimeoutMs,
            long baseBackoffMs,
            long maxBackoffMs,
            int maxRetries) {

        String selectSql = "SELECT id, COALESCE(aggregate_id, trace_id) AS agg_key, "
                + topicColumn + " AS topic_name, payload, retry_count "
                + "FROM " + schema + ".outbox_events "
                + "WHERE status = 'PENDING' AND next_attempt_at <= CURRENT_TIMESTAMP "
                + "ORDER BY id ASC LIMIT ? FOR UPDATE SKIP LOCKED";

        String publishSql = "UPDATE " + schema + ".outbox_events "
                + "SET status = 'PUBLISHED', sent_at = CURRENT_TIMESTAMP, last_error = NULL WHERE id = ?";

        String failSql = "UPDATE " + schema + ".outbox_events "
                + "SET status = ?, retry_count = ?, next_attempt_at = ?, last_error = ? WHERE id = ?";

        RelayBatchOutcome outcome = transactionTemplate.execute(tx -> {
            List<OutboxRow> rows = jdbcTemplate.query(
                    selectSql,
                    (rs, rowNum) -> new OutboxRow(
                            rs.getLong("id"),
                            rs.getString("agg_key"),
                            rs.getString("topic_name"),
                            rs.getString("payload"),
                            rs.getInt("retry_count")),
                    batchSize);

            int published = 0;
            int retried = 0;
            int permanentlyFailed = 0;

            for (OutboxRow row : rows) {
                try {
                    kafkaTemplate.send(row.topic(), row.aggregateKey(), row.payload())
                            .get(sendTimeoutMs, TimeUnit.MILLISECONDS);
                    jdbcTemplate.update(publishSql, row.id());
                    published++;
                } catch (Exception ex) {
                    if (ex instanceof InterruptedException) {
                        Thread.currentThread().interrupt();
                    }
                    int nextRetry = row.retryCount() + 1;
                    boolean exhausted = nextRetry >= maxRetries;
                    String nextStatus = exhausted ? "FAILED" : "PENDING";
                    long delayMs = computeBackoffMs(nextRetry, baseBackoffMs, maxBackoffMs);
                    Timestamp nextAttemptAt = Timestamp.from(Instant.now().plusMillis(delayMs));
                    String errMsg = truncate(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getName(), 480);

                    jdbcTemplate.update(failSql, nextStatus, nextRetry, nextAttemptAt, errMsg, row.id());
                    if (exhausted) {
                        permanentlyFailed++;
                        LOG.error("Outbox event id={} topic={} exhausted {} retries: {}",
                                row.id(), row.topic(), maxRetries, errMsg);
                    } else {
                        retried++;
                        LOG.warn("Outbox publish failed for id={} topic={} (attempt {}); retry at +{}ms: {}",
                                row.id(), row.topic(), nextRetry, delayMs, errMsg);
                    }
                }
            }
            return new RelayBatchOutcome(rows.size(), published, retried, permanentlyFailed);
        });

        return outcome != null ? outcome : new RelayBatchOutcome(0, 0, 0, 0);
    }

    public static long computeBackoffMs(int retryAttempt, long baseBackoffMs, long maxBackoffMs) {
        long shift = Math.min(20, Math.max(0, retryAttempt - 1));
        long backoff = baseBackoffMs * (1L << shift);
        return Math.min(maxBackoffMs, Math.max(1L, backoff));
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value;
        }
        return value.substring(0, maxLen);
    }

    private record OutboxRow(Long id, String aggregateKey, String topic, String payload, int retryCount) {
    }

    public record RelayBatchOutcome(int fetched, int published, int retried, int permanentlyFailed) {
    }
}
