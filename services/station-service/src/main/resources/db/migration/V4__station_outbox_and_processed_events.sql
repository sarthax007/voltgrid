-- Station Service V4 Migration: transactional outbox_events and consumer processed_events

CREATE TABLE IF NOT EXISTS station_schema.outbox_events (
    id BIGSERIAL PRIMARY KEY,
    aggregate_id VARCHAR(100) NOT NULL,
    trace_id VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PUBLISHED', 'SENT', 'FAILED')),
    retry_count INT NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_error VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_station_outbox_pending
    ON station_schema.outbox_events(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS station_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);
