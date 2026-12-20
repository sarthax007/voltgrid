-- User Service V2 Migration: user phone column and driver vehicles table

ALTER TABLE user_schema.users
    ADD COLUMN IF NOT EXISTS phone VARCHAR(30);

CREATE TABLE IF NOT EXISTS user_schema.vehicles (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES user_schema.users(id) ON DELETE CASCADE,
    make VARCHAR(100),
    model VARCHAR(100),
    license_plate VARCHAR(30),
    connector_type VARCHAR(20) NOT NULL
        CHECK (connector_type IN ('CCS2', 'CCS', 'CHADEMO', 'TYPE_2', 'TESLA', 'J1772', 'GB_T')),
    battery_kwh NUMERIC(6, 2) NOT NULL CHECK (battery_kwh > 0),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_vehicles_user_id ON user_schema.vehicles(user_id);
CREATE INDEX IF NOT EXISTS idx_vehicles_connector ON user_schema.vehicles(connector_type);
