-- Ledger Service V2 Migration:
-- Chart-of-accounts expansion, transaction references/reversals, outbox, processed_events,
-- ShedLock, and imbalance alerts.

ALTER TABLE ledger_schema.accounts
    DROP CONSTRAINT IF EXISTS accounts_account_type_check;

ALTER TABLE ledger_schema.accounts
    ADD CONSTRAINT accounts_account_type_check
        CHECK (account_type IN (
            'DRIVER',
            'PLATFORM',
            'OPERATOR',
            'DRIVER_RECEIVABLE',
            'PAYMENT_CLEARING',
            'OPERATOR_PAYABLE',
            'PLATFORM_FEE_REVENUE',
            'TAX_PAYABLE',
            'REFUND_LIABILITY'
        ));

ALTER TABLE ledger_schema.ledger_entries
    ADD COLUMN IF NOT EXISTS reference_id VARCHAR(100),
    ADD COLUMN IF NOT EXISTS reference_type VARCHAR(64),
    ADD COLUMN IF NOT EXISTS reversal_of_txn_id VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_ledger_entries_reference_id
    ON ledger_schema.ledger_entries(reference_id);

CREATE TABLE IF NOT EXISTS ledger_schema.outbox_events (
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

CREATE INDEX IF NOT EXISTS idx_ledger_outbox_pending
    ON ledger_schema.outbox_events(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS ledger_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);

CREATE TABLE IF NOT EXISTS ledger_schema.ledger_imbalance_alerts (
    id BIGSERIAL PRIMARY KEY,
    checked_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    imbalanced_txn_count INT NOT NULL,
    global_net_delta NUMERIC(14, 4) NOT NULL,
    details VARCHAR(1000) NOT NULL
);

CREATE TABLE IF NOT EXISTS ledger_schema.shedlock (
    name VARCHAR(64) NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);
