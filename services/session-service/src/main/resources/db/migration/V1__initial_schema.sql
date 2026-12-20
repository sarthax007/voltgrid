-- Session Service Initial Schema
-- V1__initial_schema.sql

CREATE SCHEMA IF NOT EXISTS session_schema;

CREATE TABLE session_schema.sessions (
    id BIGSERIAL PRIMARY KEY,
    reservation_id BIGINT NOT NULL,
    charger_id BIGINT NOT NULL,
    user_id VARCHAR(100) NOT NULL,
    external_session_ref VARCHAR(128),
    started_at TIMESTAMP,
    ended_at TIMESTAMP,
    energy_kwh NUMERIC(10, 4) NOT NULL DEFAULT 0.0000,
    status VARCHAR(30) NOT NULL DEFAULT 'STARTING'
        CHECK (status IN ('STARTING', 'CHARGING', 'COMPLETED', 'FAILED')),
    version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP
);

CREATE INDEX idx_sessions_reservation_id ON session_schema.sessions(reservation_id);
CREATE INDEX idx_sessions_charger_id ON session_schema.sessions(charger_id);
CREATE INDEX idx_sessions_status ON session_schema.sessions(status);

-- Partitioned meter_readings table (daily partitions)
CREATE SEQUENCE IF NOT EXISTS session_schema.meter_readings_id_seq;

CREATE TABLE session_schema.meter_readings (
    id BIGINT NOT NULL DEFAULT nextval('session_schema.meter_readings_id_seq'),
    session_id BIGINT NOT NULL REFERENCES session_schema.sessions(id) ON DELETE CASCADE,
    ts TIMESTAMP NOT NULL,
    kwh NUMERIC(12, 4) NOT NULL CHECK (kwh >= 0),
    power_kw NUMERIC(10, 3) NOT NULL CHECK (power_kw >= 0),
    seq_no BIGINT,
    PRIMARY KEY (id, ts)
) PARTITION BY RANGE (ts);

CREATE TABLE session_schema.meter_readings_2026_12_20
    PARTITION OF session_schema.meter_readings
    FOR VALUES FROM ('2026-12-20 00:00:00') TO ('2026-12-21 00:00:00');

CREATE TABLE session_schema.meter_readings_2026_12_21
    PARTITION OF session_schema.meter_readings
    FOR VALUES FROM ('2026-12-21 00:00:00') TO ('2026-12-22 00:00:00');

CREATE TABLE session_schema.meter_readings_default
    PARTITION OF session_schema.meter_readings DEFAULT;

CREATE INDEX idx_meter_readings_session_ts ON session_schema.meter_readings(session_id, ts);

CREATE TABLE session_schema.outbox_events (
    id BIGSERIAL PRIMARY KEY,
    aggregate_id VARCHAR(100) NOT NULL,
    trace_id VARCHAR(64) NOT NULL,
    topic VARCHAR(128) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP
);

CREATE INDEX idx_session_outbox_status ON session_schema.outbox_events(status);
CREATE INDEX idx_session_outbox_trace ON session_schema.outbox_events(trace_id);
