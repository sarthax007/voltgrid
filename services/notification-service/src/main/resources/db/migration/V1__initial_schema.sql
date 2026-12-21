-- Notification Service V1 Schema: notifications, processed_events, shedlock

CREATE SCHEMA IF NOT EXISTS notification_schema;

CREATE TABLE IF NOT EXISTS notification_schema.notifications (
    id BIGSERIAL PRIMARY KEY,
    user_id VARCHAR(128),
    operator_id BIGINT,
    channel VARCHAR(20) NOT NULL
        CHECK (channel IN ('EMAIL', 'SMS', 'PUSH', 'IN_APP')),
    template_code VARCHAR(64) NOT NULL,
    subject VARCHAR(255) NOT NULL,
    body TEXT NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    retry_count INT NOT NULL DEFAULT 0,
    max_retries INT NOT NULL DEFAULT 3,
    next_attempt_at TIMESTAMP,
    last_error VARCHAR(500),
    correlation_id VARCHAR(128),
    event_id VARCHAR(128),
    source_topic VARCHAR(128),
    read_at TIMESTAMP,
    sent_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_notification_recipient CHECK (user_id IS NOT NULL OR operator_id IS NOT NULL)
);

CREATE UNIQUE INDEX IF NOT EXISTS uq_notifications_event_channel
    ON notification_schema.notifications(event_id, channel)
    WHERE event_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_notifications_user_created
    ON notification_schema.notifications(user_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_notifications_operator_created
    ON notification_schema.notifications(operator_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS idx_notifications_retry_due
    ON notification_schema.notifications(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS notification_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);

CREATE TABLE IF NOT EXISTS notification_schema.shedlock (
    name VARCHAR(64) NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);
