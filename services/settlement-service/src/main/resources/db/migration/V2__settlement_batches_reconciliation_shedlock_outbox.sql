-- Settlement Service V2 Migration:
-- Payout items & session linkage, settled_sessions projection, reconciliation runs/discrepancies,
-- outbox retry/backoff support, processed_events, and ShedLock.

ALTER TABLE settlement_schema.payouts
    ADD COLUMN IF NOT EXISTS currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    ADD COLUMN IF NOT EXISTS ledger_txn_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS session_ids TEXT,
    ADD COLUMN IF NOT EXISTS session_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS failure_reason VARCHAR(500),
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS settlement_schema.settled_sessions (
    session_id BIGINT PRIMARY KEY,
    invoice_id BIGINT,
    operator_id BIGINT NOT NULL,
    user_id VARCHAR(100) NOT NULL,
    payment_id BIGINT,
    captured_amount NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    platform_fee_amount NUMERIC(14, 2) NOT NULL DEFAULT 0.00,
    operator_net_amount NUMERIC(14, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    settled_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_settled_sessions_op_time
    ON settlement_schema.settled_sessions(operator_id, settled_at);

CREATE TABLE IF NOT EXISTS settlement_schema.payout_items (
    id BIGSERIAL PRIMARY KEY,
    payout_id BIGINT NOT NULL REFERENCES settlement_schema.payouts(id) ON DELETE CASCADE,
    operator_id BIGINT NOT NULL,
    session_id BIGINT NOT NULL,
    invoice_id BIGINT,
    amount NUMERIC(14, 2) NOT NULL,
    ledger_txn_id VARCHAR(64),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_payout_items_operator_session UNIQUE (operator_id, session_id)
);

ALTER TABLE settlement_schema.outbox_events
    DROP CONSTRAINT IF EXISTS outbox_events_status_check;

ALTER TABLE settlement_schema.outbox_events
    ADD CONSTRAINT outbox_events_status_check
        CHECK (status IN ('PENDING', 'PUBLISHED', 'SENT', 'FAILED')),
    ADD COLUMN IF NOT EXISTS retry_count INT NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ADD COLUMN IF NOT EXISTS last_error VARCHAR(500);

CREATE INDEX IF NOT EXISTS idx_settlement_outbox_pending
    ON settlement_schema.outbox_events(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS settlement_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);

CREATE TABLE IF NOT EXISTS settlement_schema.reconciliation_runs (
    id BIGSERIAL PRIMARY KEY,
    ran_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    payments_checked INT NOT NULL DEFAULT 0,
    reservations_checked INT NOT NULL DEFAULT 0,
    invoices_checked INT NOT NULL DEFAULT 0,
    discrepancy_count INT NOT NULL DEFAULT 0,
    repaired_count INT NOT NULL DEFAULT 0,
    alert_triggered BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS settlement_schema.reconciliation_discrepancies (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES settlement_schema.reconciliation_runs(id) ON DELETE CASCADE,
    discrepancy_type VARCHAR(64) NOT NULL,
    entity_ref VARCHAR(128) NOT NULL,
    expected_value VARCHAR(255),
    actual_value VARCHAR(255),
    auto_repaired BOOLEAN NOT NULL DEFAULT FALSE,
    resolution_notes VARCHAR(500),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS settlement_schema.shedlock (
    name VARCHAR(64) NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);
