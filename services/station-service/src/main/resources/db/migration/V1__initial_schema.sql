-- Station Service Initial Schema
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS station_schema;

CREATE TABLE station_schema.stations (
    id BIGSERIAL PRIMARY KEY,
    external_id VARCHAR(255) NOT NULL UNIQUE,
    name VARCHAR(255) NOT NULL,
    geohash VARCHAR(10) NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    connector_type VARCHAR(20) NOT NULL CHECK (connector_type IN ('CCS', 'CHADEMO', 'TYPE_2', 'TESLA', 'J1772')),
    power_kw INTEGER NOT NULL,
    price_per_kwh DOUBLE PRECISION NOT NULL,
    operator_id VARCHAR(36) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    status VARCHAR(20) NOT NULL DEFAULT 'AVAILABLE' CHECK (status IN ('AVAILABLE', 'IN_USE', 'OUT_OF_SERVICE', 'MAINTENANCE'))
);

-- Indexes for geohash-based search
CREATE INDEX idx_stations_geohash ON station_schema.stations(geohash);
CREATE INDEX idx_stations_connector ON station_schema.stations(connector_type);
CREATE INDEX idx_stations_power ON station_schema.stations(power_kw);
CREATE INDEX idx_stations_price ON station_schema.stations(price_per_kwh);
CREATE INDEX idx_stations_active ON station_schema.stations(is_active);
CREATE INDEX idx_stations_operator ON station_schema.stations(operator_id);

-- Comment: Geohash prefix search for radius-based queries
-- p95 < 300ms target over 20,000 seeded chargers