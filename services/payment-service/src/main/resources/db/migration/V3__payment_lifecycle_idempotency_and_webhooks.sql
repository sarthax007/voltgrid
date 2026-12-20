-- Payment Service V3 Migration: lifecycle states, optimistic locking, idempotency records, and webhooks

ALTER TABLE payment_schema.payments
    DROP CONSTRAINT IF EXISTS payments_status_check,
    DROP CONSTRAINT IF EXISTS payments_gateway_mode_check;

ALTER TABLE payment_schema.payments
    ALTER COLUMN transaction_id TYPE VARCHAR(64),
    ADD COLUMN IF NOT EXISTS authorized_amount DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS captured_amount DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    ADD COLUMN IF NOT EXISTS refunded_amount DOUBLE PRECISION NOT NULL DEFAULT 0.0,
    ADD COLUMN IF NOT EXISTS currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    ADD COLUMN IF NOT EXISTS failure_reason VARCHAR(255),
    ADD COLUMN IF NOT EXISTS request_hash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

ALTER TABLE payment_schema.payments
    ADD CONSTRAINT payments_status_check
        CHECK (status IN ('PENDING', 'AUTHORIZED', 'CAPTURED', 'COMPLETED', 'FAILED', 'REFUNDED')),
    ADD CONSTRAINT payments_gateway_mode_check
        CHECK (gateway_mode IN ('success', 'failure', 'decline', 'slow', 'timeout', 'duplicate_webhook'));

CREATE INDEX IF NOT EXISTS idx_payments_gateway_ref ON payment_schema.payments(gateway_ref);

CREATE TABLE IF NOT EXISTS payment_schema.payment_idempotency_keys (
    id BIGSERIAL PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    operation VARCHAR(30) NOT NULL CHECK (operation IN ('PREAUTH', 'CAPTURE', 'REFUND')),
    request_hash VARCHAR(64) NOT NULL,
    payment_id BIGINT REFERENCES payment_schema.payments(id),
    response_status INT NOT NULL,
    response_body JSONB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_payment_idempotency_payment_id
    ON payment_schema.payment_idempotency_keys(payment_id);

CREATE TABLE IF NOT EXISTS payment_schema.payment_webhook_events (
    id BIGSERIAL PRIMARY KEY,
    event_id VARCHAR(128) NOT NULL UNIQUE,
    gateway_ref VARCHAR(128) NOT NULL,
    event_type VARCHAR(64) NOT NULL,
    payload JSONB NOT NULL,
    received_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_payment_webhooks_gateway_ref
    ON payment_schema.payment_webhook_events(gateway_ref);
