-- Payment Service V4 Migration: outbox aggregate_id/retry/backoff columns and processed_events

ALTER TABLE payment_schema.outbox_events
    DROP CONSTRAINT IF EXISTS outbox_events_status_check;

ALTER TABLE payment_schema.outbox_events
    ADD CONSTRAINT outbox_events_status_check
        CHECK (status IN ('PENDING', 'PUBLISHED', 'SENT', 'FAILED')),
    ADD COLUMN IF NOT EXISTS aggregate_id VARCHAR(100),
    ADD COLUMN IF NOT EXISTS retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(500);

CREATE INDEX IF NOT EXISTS idx_pay_outbox_pending
    ON payment_schema.outbox_events(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS payment_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);
