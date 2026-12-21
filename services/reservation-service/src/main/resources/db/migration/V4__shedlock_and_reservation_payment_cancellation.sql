-- Reservation Service V4 Migration: ShedLock table and payment/cancellation lifecycle columns

CREATE TABLE IF NOT EXISTS reservation_schema.shedlock (
    name VARCHAR(64) NOT NULL PRIMARY KEY,
    lock_until TIMESTAMP NOT NULL,
    locked_at TIMESTAMP NOT NULL,
    locked_by VARCHAR(255) NOT NULL
);

ALTER TABLE reservation_schema.reservations
    ADD COLUMN IF NOT EXISTS station_id BIGINT,
    ADD COLUMN IF NOT EXISTS payment_id BIGINT,
    ADD COLUMN IF NOT EXISTS payment_status VARCHAR(30),
    ADD COLUMN IF NOT EXISTS refunded_amount NUMERIC(10, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS cancellation_reason VARCHAR(500),
    ADD COLUMN IF NOT EXISTS cancelled_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS expires_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_reservations_status_expires_at
    ON reservation_schema.reservations(status, expires_at);

CREATE INDEX IF NOT EXISTS idx_reservations_status_start_time
    ON reservation_schema.reservations(status, start_time);
