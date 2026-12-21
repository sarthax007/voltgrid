package com.ev.charging.shared.kafka;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Deduplicates consumed Kafka events per {@code (event_id, consumer_group)} in PostgreSQL.
 */
public final class ProcessedEventJdbcStore {

    private ProcessedEventJdbcStore() {
    }

    /**
     * Inserts {@code (eventId, consumerGroup, topic)} if not previously processed.
     *
     * @return {@code true} if newly inserted (caller should process); {@code false} if duplicate.
     */
    public static boolean tryMarkProcessed(
            JdbcTemplate jdbcTemplate,
            String schema,
            String eventId,
            String consumerGroup,
            String topic) {
        String sql = "INSERT INTO " + schema + ".processed_events (event_id, consumer_group, topic) "
                + "VALUES (?, ?, ?) ON CONFLICT (event_id, consumer_group) DO NOTHING";
        int updated = jdbcTemplate.update(sql, eventId, consumerGroup, topic);
        return updated == 1;
    }
}
