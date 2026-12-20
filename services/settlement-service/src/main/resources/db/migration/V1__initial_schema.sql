-- Settlement Service Initial Schema
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS settlement_schema;

CREATE TABLE settlement_schema.payouts (
    id BIGSERIAL PRIMARY KEY,
    operator_id BIGINT NOT NULL,
    period_start TIMESTAMP NOT NULL,
    period_end TIMESTAMP NOT NULL,
    amount NUMERIC(14, 2) NOT NULL CHECK (amount >= 0),
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'PROCESSING', 'PAID', 'FAILED')),
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

CREATE INDEX idx_payouts_operator_period ON settlement_schema.payouts(operator_id, period_start, period_end);
CREATE INDEX idx_payouts_status ON settlement_schema.payouts(status);

CREATE TABLE settlement_schema.outbox_events (
    id BIGSERIAL PRIMARY KEY,
    aggregate_id VARCHAR(100) NOT NULL,
    trace_id VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP
);

CREATE INDEX idx_settlement_outbox_status ON settlement_schema.outbox_events(status);
CREATE INDEX idx_settlement_outbox_trace ON settlement_schema.outbox_events(trace_id);
