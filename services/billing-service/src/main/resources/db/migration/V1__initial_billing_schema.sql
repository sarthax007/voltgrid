-- Billing Service Initial Schema
-- V1__initial_billing_schema.sql

CREATE SCHEMA IF NOT EXISTS billing_schema;

CREATE TABLE IF NOT EXISTS billing_schema.invoices (
    id BIGSERIAL PRIMARY KEY,
    invoice_number VARCHAR(64) NOT NULL UNIQUE,
    session_id BIGINT NOT NULL UNIQUE,
    reservation_id BIGINT NOT NULL DEFAULT 0,
    user_id VARCHAR(100) NOT NULL,
    operator_id BIGINT NOT NULL DEFAULT 1,
    payment_id BIGINT,
    energy_kwh NUMERIC(12, 4) NOT NULL,
    unit_price_per_kwh NUMERIC(10, 4) NOT NULL,
    energy_amount NUMERIC(12, 2) NOT NULL,
    session_fee NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    idle_minutes INT NOT NULL DEFAULT 0,
    free_idle_minutes INT NOT NULL DEFAULT 10,
    idle_fee_per_min NUMERIC(10, 4) NOT NULL DEFAULT 0.0000,
    idle_fee NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    subtotal_amount NUMERIC(12, 2) NOT NULL,
    gst_rate NUMERIC(6, 4) NOT NULL DEFAULT 0.1800,
    tax_amount NUMERIC(12, 2) NOT NULL,
    total_amount NUMERIC(12, 2) NOT NULL,
    commission_pct NUMERIC(6, 4) NOT NULL DEFAULT 0.1000,
    platform_fee_amount NUMERIC(12, 2) NOT NULL,
    operator_net_amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'INR',
    settlement_status VARCHAR(40) NOT NULL DEFAULT 'PENDING',
    captured_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    refunded_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    pdf_content BYTEA NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_invoices_user_id ON billing_schema.invoices(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_invoices_operator_id ON billing_schema.invoices(operator_id);

CREATE TABLE IF NOT EXISTS billing_schema.outbox_events (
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

CREATE INDEX IF NOT EXISTS idx_billing_outbox_pending
    ON billing_schema.outbox_events(status, next_attempt_at, id);

CREATE TABLE IF NOT EXISTS billing_schema.processed_events (
    event_id VARCHAR(128) NOT NULL,
    consumer_group VARCHAR(160) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id, consumer_group)
);
