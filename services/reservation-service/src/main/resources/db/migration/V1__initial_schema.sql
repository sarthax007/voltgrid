-- Reservation Service Initial Schema
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS reservation_schema;

CREATE TABLE reservation_schema.reservations (
    id BIGSERIAL PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    charger_id BIGINT NOT NULL,
    user_id VARCHAR(100) NOT NULL,
    start_time TIMESTAMP NOT NULL,
    end_time TIMESTAMP NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING_PAYMENT' CHECK (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'EXPIRED', 'NO_SHOW')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

-- Indexes
CREATE INDEX idx_reservations_charger ON reservation_schema.reservations(charger_id);
CREATE INDEX idx_reservations_status ON reservation_schema.reservations(status);
CREATE INDEX idx_reservations_time_range ON reservation_schema.reservations(start_time, end_time);

-- PostgreSQL Exclusion Constraint: No overlapping time ranges per charger
-- This ensures only one reservation per charger slot at any given time
ALTER TABLE reservation_schema.reservations
ADD CONSTRAINT no_overlapping_reservations
EXCLUDE USING GIST (charger_id WITH =, tsrange(start_time, end_time) WITH &&);

-- Comment:
-- State machine: PENDING_PAYMENT → CONFIRMED → IN_PROGRESS → COMPLETED / CANCELLED → EXPIRED → NO_SHOW
-- Redis slot lock: 3 minute TTL, owner-only release, database row lock fallback
-- Idempotency-key storage: same key returns same response; different body returns conflict