-- Payment Service Initial Schema
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS payment_schema;

CREATE TABLE payment_schema.payments (
    id BIGSERIAL PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    amount DOUBLE PRECISION NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'REFUNDED')),
    transaction_id VARCHAR(36),
    gateway_mode VARCHAR(20) NOT NULL DEFAULT 'success' CHECK (gateway_mode IN ('success', 'failure', 'slow')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

-- Indexes
CREATE INDEX idx_payments_idempotency ON payment_schema.payments(idempotency_key);
CREATE INDEX idx_payments_status ON payment_schema.payments(status);

-- Outbox table for event persistence
CREATE TABLE payment_schema.outbox_events (
    id BIGSERIAL PRIMARY KEY,
    trace_id VARCHAR(36) NOT NULL UNIQUE,
    type VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED'))
);

-- Indexes for outbox
CREATE INDEX idx_outbox_trace ON payment_schema.outbox_events(trace_id);
CREATE INDEX idx_outbox_status ON payment_schema.outbox_events(status);