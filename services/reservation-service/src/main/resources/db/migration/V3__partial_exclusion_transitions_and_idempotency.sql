-- Reservation Service V3 Migration: partial active-status exclusion constraint,
-- transition audit history, idempotency-key storage, and DB row-lock anchors

ALTER TABLE reservation_schema.reservations
    DROP CONSTRAINT IF EXISTS no_overlapping_reservations;

ALTER TABLE reservation_schema.reservations
    ADD CONSTRAINT chk_reservations_time_order CHECK (end_time > start_time),
    ADD CONSTRAINT no_overlapping_reservations
        EXCLUDE USING gist (
            charger_id WITH =,
            tsrange(start_time, end_time, '[)') WITH &&
        )
        WHERE (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'IN_PROGRESS'));

CREATE TABLE IF NOT EXISTS reservation_schema.reservation_transitions (
    id BIGSERIAL PRIMARY KEY,
    reservation_id BIGINT NOT NULL REFERENCES reservation_schema.reservations(id) ON DELETE CASCADE,
    from_status VARCHAR(30),
    to_status VARCHAR(30) NOT NULL CHECK (to_status IN (
        'PENDING_PAYMENT', 'CONFIRMED', 'IN_PROGRESS', 'COMPLETED', 'CANCELLED', 'EXPIRED', 'NO_SHOW'
    )),
    reason VARCHAR(500) NOT NULL,
    actor VARCHAR(120),
    transitioned_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_res_transitions_reservation_id
    ON reservation_schema.reservation_transitions(reservation_id, transitioned_at);

CREATE TABLE IF NOT EXISTS reservation_schema.reservation_idempotency_keys (
    id BIGSERIAL PRIMARY KEY,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    operation VARCHAR(40) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    reservation_id BIGINT REFERENCES reservation_schema.reservations(id),
    response_status INT NOT NULL,
    response_body JSONB NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_res_idempotency_reservation_id
    ON reservation_schema.reservation_idempotency_keys(reservation_id);

CREATE TABLE IF NOT EXISTS reservation_schema.charger_lock_anchors (
    charger_id BIGINT PRIMARY KEY,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);
