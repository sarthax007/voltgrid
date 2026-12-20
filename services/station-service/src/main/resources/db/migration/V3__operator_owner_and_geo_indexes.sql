-- Station Service V3 Migration: operator owner_user_id, CCS2 on stations, and geo/pattern search indexes

ALTER TABLE station_schema.operators
    ADD COLUMN IF NOT EXISTS owner_user_id BIGINT;

CREATE INDEX IF NOT EXISTS idx_operators_owner_user_id
    ON station_schema.operators(owner_user_id);

ALTER TABLE station_schema.stations
    DROP CONSTRAINT IF EXISTS stations_connector_type_check;

ALTER TABLE station_schema.stations
    ADD CONSTRAINT stations_connector_type_check
    CHECK (connector_type IN ('CCS2', 'CCS', 'CHADEMO', 'TYPE_2', 'TESLA', 'J1772'));

CREATE INDEX IF NOT EXISTS idx_stations_geohash_pattern
    ON station_schema.stations(geohash varchar_pattern_ops);

CREATE INDEX IF NOT EXISTS idx_stations_active_lat_lng
    ON station_schema.stations(is_active, latitude, longitude);

CREATE INDEX IF NOT EXISTS idx_chargers_station_connector_power
    ON station_schema.chargers(station_id, connector_type, power_kw);
