-- Reservation Service V2 Migration: optimistic locking version, deposit amount, and outbox_events

ALTER TABLE reservation_schema.reservations
    ADD COLUMN IF NOT EXISTS deposit_amount NUMERIC(10, 2) NOT NULL DEFAULT 0.00,
    ADD COLUMN IF NOT EXISTS quoted_price_per_kwh NUMERIC(10, 4),
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_reservations_user_status
    ON reservation_schema.reservations(user_id, status);

CREATE TABLE IF NOT EXISTS reservation_schema.outbox_events (
    id BIGSERIAL PRIMARY KEY,
    aggregate_id VARCHAR(100) NOT NULL,
    trace_id VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_res_outbox_status ON reservation_schema.outbox_events(status);
CREATE INDEX IF NOT EXISTS idx_res_outbox_trace ON reservation_schema.outbox_events(trace_id);
