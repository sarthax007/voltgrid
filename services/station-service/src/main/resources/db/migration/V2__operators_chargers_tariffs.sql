-- Station Service V2 Migration: operators, chargers, tariffs and station FK/address

CREATE TABLE IF NOT EXISTS station_schema.operators (
    id BIGSERIAL PRIMARY KEY,
    operator_code VARCHAR(36) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    api_type VARCHAR(20) NOT NULL CHECK (api_type IN ('REST', 'OCPP')),
    commission_pct NUMERIC(5, 2) NOT NULL DEFAULT 10.00 CHECK (commission_pct >= 0 AND commission_pct <= 100),
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE', 'SUSPENDED')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

ALTER TABLE station_schema.stations
    ADD COLUMN IF NOT EXISTS address VARCHAR(500),
    ADD COLUMN IF NOT EXISTS operator_pk BIGINT REFERENCES station_schema.operators(id);

CREATE INDEX IF NOT EXISTS idx_stations_operator_pk ON station_schema.stations(operator_pk);

CREATE TABLE IF NOT EXISTS station_schema.chargers (
    id BIGSERIAL PRIMARY KEY,
    station_id BIGINT NOT NULL REFERENCES station_schema.stations(id) ON DELETE CASCADE,
    external_ref VARCHAR(255) NOT NULL UNIQUE,
    connector_type VARCHAR(20) NOT NULL
        CHECK (connector_type IN ('CCS2', 'CCS', 'CHADEMO', 'TYPE_2', 'TESLA', 'J1772')),
    power_kw INTEGER NOT NULL CHECK (power_kw > 0),
    status VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE'
        CHECK (status IN ('AVAILABLE', 'OCCUPIED', 'IN_USE', 'FAULTED', 'OUT_OF_SERVICE', 'MAINTENANCE', 'UNKNOWN')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_chargers_station_id ON station_schema.chargers(station_id);
CREATE INDEX IF NOT EXISTS idx_chargers_status ON station_schema.chargers(status);
CREATE INDEX IF NOT EXISTS idx_chargers_connector ON station_schema.chargers(connector_type);

CREATE TABLE IF NOT EXISTS station_schema.tariffs (
    id BIGSERIAL PRIMARY KEY,
    operator_id BIGINT NOT NULL REFERENCES station_schema.operators(id) ON DELETE CASCADE,
    station_id BIGINT REFERENCES station_schema.stations(id) ON DELETE CASCADE,
    charger_id BIGINT REFERENCES station_schema.chargers(id) ON DELETE CASCADE,
    base_price_per_kwh NUMERIC(10, 4) NOT NULL CHECK (base_price_per_kwh >= 0),
    idle_fee_per_min NUMERIC(10, 4) NOT NULL DEFAULT 0.0000 CHECK (idle_fee_per_min >= 0),
    valid_from TIMESTAMP NOT NULL,
    valid_to TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_tariffs_operator ON station_schema.tariffs(operator_id);
CREATE INDEX IF NOT EXISTS idx_tariffs_station ON station_schema.tariffs(station_id);
CREATE INDEX IF NOT EXISTS idx_tariffs_charger ON station_schema.tariffs(charger_id);
CREATE INDEX IF NOT EXISTS idx_tariffs_valid_window ON station_schema.tariffs(valid_from, valid_to);
