-- Payment Service V2 Migration: user_id, reservation_id, payment_type, gateway_ref

ALTER TABLE payment_schema.payments
    ADD COLUMN IF NOT EXISTS user_id VARCHAR(100),
    ADD COLUMN IF NOT EXISTS reservation_id BIGINT,
    ADD COLUMN IF NOT EXISTS payment_type VARCHAR(30) NOT NULL DEFAULT 'PREAUTH'
        CHECK (payment_type IN ('PREAUTH', 'CAPTURE', 'REFUND', 'PAYOUT')),
    ADD COLUMN IF NOT EXISTS gateway_ref VARCHAR(128);

CREATE INDEX IF NOT EXISTS idx_payments_user_id ON payment_schema.payments(user_id);
CREATE INDEX IF NOT EXISTS idx_payments_reservation_id ON payment_schema.payments(reservation_id);
