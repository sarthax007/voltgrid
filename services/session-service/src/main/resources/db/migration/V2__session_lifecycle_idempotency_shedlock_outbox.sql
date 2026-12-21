-- Session Service V2 Migration:
-- Lifecycle telemetry fields, idempotency, ShedLock, daily partition helpers,
-- processed_events consumer deduplication, and outbox relay support.

ALTER TABLE session_schema.sessions
    DROP CONSTRAINT IF EXISTS sessions_status_check;

ALTER TABLE session_schema.sessions
    ADD CONSTRAINT sessions_status_check
        CHECK (status IN ('STARTING', 'CHARGING', 'STOPPING', 'COMPLETED', 'FAILED')),
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128),
    ADD COLUMN IF NOT EXISTS operator_code VARCHAR(64),
    ADD COLUMN IF NOT EXISTS quoted_price_per_kwh NUMERIC(10, 4) NOT NULL DEFAULT 18.0000,
    ADD COLUMN IF NOT EXISTS current_power_kw NUMERIC(10, 3) NOT NULL DEFAULT 0.000,
    ADD COLUMN IF NOT EXISTS peak_power_kw NUMERIC(10, 3) NOT NULL DEFAULT 0.000,
    ADD COLUMN IF NOT EXISTS avg_power_kw NUMERIC(10, 3) NOT NULL DEFAULT 0.000,
    ADD COLUMN IF NOT EXISTS soc_percent INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS cost_so_far NUMERIC(12, 4) NOT NULL DEFAULT 0.0000,
    ADD COLUMN IF NOT EXISTS last_seq_no BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS last_meter_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS reading_count BIGINT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS failure_reason VARCHAR(500);

CREATE UNIQUE INDEX IF NOT EXISTS uq_sessions_idempotency_key
    ON session_schema.sessions(idempotency_key)
    WHERE idempotency_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_sessions_user_created
    ON session_schema.sessions(user_id, created_at DESC);

ALTER TABLE session_schema.meter_readings
    ADD COLUMN IF NOT EXISTS voltage_v NUMERIC(10, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS current_a NUMERIC(10, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS soc_percent INT NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS session_schema.session_idempotency (
    idempotency_key VARCHAR(128) PRIMARY KEY,
    operation VARCHAR(32) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    http_status INT NOT NULL,
    session_id BIGINT NOT NULL REFERENCES session_schema.sessions(id) ON DELETE CASCADE,
    response_body JSONB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE session_schema.outbox_events
    DROP CONSTRAINT IF EXISTS outbox_events_status_check;

ALTER TABLE session_schema.outbox_events
    ADD CONSTRAINT outbox_events_status_check
        CHECK (status IN ('PENDING', 'PUBLISHED', 'SENT', 'FAILED')),
    ADD COLUMN IF NOT EXISTS retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(500);

CREATE INDEX IF NOT EXISTS idx_session_outbox_pending
    ON session_schema.outbox_events(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS session_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);

CREATE TABLE IF NOT EXISTS session_schema.shedlock (
    name VARCHAR(64) NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);
