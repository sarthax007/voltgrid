# VOLTGRID — Entity Relationship Diagram & Schema Reference

Matches the Flyway migrations across all 7 isolated PostgreSQL 16 schemas. Each microservice owns and queries only its own schema; cross-service references are logical IDs or events.

```mermaid
erDiagram
    %% user_schema (user-service)
    USERS ||--o{ VEHICLES : "owns"
    USERS {
        bigserial id PK
        varchar email UK
        varchar phone
        varchar password_hash
        varchar role
        varchar username UK
        timestamp created_at
    }
    VEHICLES {
        bigserial id PK
        bigint user_id FK
        varchar make
        varchar model
        varchar license_plate
        varchar connector_type
        numeric battery_kwh
        timestamp created_at
        timestamp updated_at
    }

    %% station_schema (station-service)
    OPERATORS ||--o{ STATIONS : "operates"
    STATIONS ||--o{ CHARGERS : "contains"
    OPERATORS ||--o{ TARIFFS : "defines"
    STATIONS ||--o{ TARIFFS : "scoped_to"
    CHARGERS ||--o{ TARIFFS : "scoped_to"
    OPERATORS {
        bigserial id PK
        varchar operator_code UK
        varchar name
        varchar api_type
        numeric commission_pct
        varchar status
        timestamp created_at
    }
    STATIONS {
        bigserial id PK
        varchar external_id UK
        varchar name
        varchar address
        varchar geohash
        double precision latitude
        double precision longitude
        varchar connector_type
        integer power_kw
        double precision price_per_kwh
        varchar operator_id
        bigint operator_pk FK
        boolean is_active
        timestamp created_at
        varchar status
    }
    CHARGERS {
        bigserial id PK
        bigint station_id FK
        varchar external_ref UK
        varchar connector_type
        integer power_kw
        varchar status
        timestamp created_at
    }
    TARIFFS {
        bigserial id PK
        bigint operator_id FK
        bigint station_id FK
        bigint charger_id FK
        numeric base_price_per_kwh
        numeric idle_fee_per_min
        timestamp valid_from
        timestamp valid_to
        timestamp created_at
    }

    %% reservation_schema (reservation-service)
    RESERVATIONS {
        bigserial id PK
        varchar idempotency_key UK
        bigint charger_id
        varchar user_id
        timestamp start_time
        timestamp end_time
        varchar status
        numeric deposit_amount
        numeric quoted_price_per_kwh
        bigint version
        timestamp created_at
        timestamp updated_at
    }
    RESERVATION_OUTBOX_EVENTS {
        bigserial id PK
        varchar aggregate_id
        varchar trace_id
        varchar topic
        jsonb payload
        varchar status
        timestamp created_at
        timestamp sent_at
    }

    %% session_schema (session-service)
    SESSIONS ||--o{ METER_READINGS : "records"
    SESSIONS {
        bigserial id PK
        bigint reservation_id
        bigint charger_id
        varchar user_id
        varchar external_session_ref
        timestamp started_at
        timestamp ended_at
        numeric energy_kwh
        varchar status
        bigint version
        timestamp created_at
        timestamp updated_at
    }
    METER_READINGS {
        bigint id PK
        bigint session_id FK
        timestamp ts PK
        numeric kwh
        numeric power_kw
        bigint seq_no
    }
    SESSION_OUTBOX_EVENTS {
        bigserial id PK
        varchar aggregate_id
        varchar trace_id
        varchar topic
        jsonb payload
        varchar status
        timestamp created_at
        timestamp sent_at
    }

    %% payment_schema (payment-service)
    PAYMENTS {
        bigserial id PK
        varchar idempotency_key UK
        varchar user_id
        bigint reservation_id
        varchar payment_type
        double precision amount
        varchar status
        varchar transaction_id
        varchar gateway_ref
        varchar gateway_mode
        timestamp created_at
        timestamp updated_at
    }
    PAYMENT_OUTBOX_EVENTS {
        bigserial id PK
        varchar trace_id UK
        varchar type
        jsonb payload
        created_at timestamp
        sent_at timestamp
        varchar status
    }

    %% ledger_schema (ledger-service)
    ACCOUNTS ||--o{ LEDGER_ENTRIES : "posts"
    ACCOUNTS {
        bigserial id PK
        varchar account_type
        varchar owner_id
        varchar currency
        timestamp created_at
    }
    LEDGER_ENTRIES {
        bigserial id PK
        varchar txn_id
        bigint account_id FK
        numeric debit
        numeric credit
        varchar description
        timestamp created_at
    }

    %% settlement_schema (settlement-service)
    PAYOUTS {
        bigserial id PK
        bigint operator_id
        timestamp period_start
        timestamp period_end
        numeric amount
        varchar status
        varchar idempotency_key UK
        timestamp created_at
        timestamp updated_at
    }
    SETTLEMENT_OUTBOX_EVENTS {
        bigserial id PK
        varchar aggregate_id
        varchar trace_id
        varchar topic
        jsonb payload
        varchar status
        timestamp created_at
        timestamp sent_at
    }
```

## Schema Ownership & Key Rules

| Service | Schema | Tables | Key Constraints & Indexes |
| --- | --- | --- | --- |
| `user-service` | `user_schema` | `users`, `vehicles` | `UNIQUE(email)`, `UNIQUE(username)`, `vehicles.user_id -> users.id` (`ON DELETE CASCADE`) |
| `station-service` | `station_schema` | `operators`, `stations`, `chargers`, `tariffs` | `UNIQUE(operator_code)`, `UNIQUE(external_id)`, `stations.operator_pk -> operators.id`, `chargers.station_id -> stations.id`, `tariffs.(operator_id, station_id, charger_id)` FKs, `idx_stations_geohash` |
| `reservation-service` | `reservation_schema` | `reservations`, `outbox_events` | `UNIQUE(idempotency_key)`, `EXCLUDE USING GIST (charger_id WITH =, tsrange(start_time, end_time) WITH &&)`, `@Version version` |
| `session-service` | `session_schema` | `sessions`, `meter_readings`, `outbox_events` | `@Version version`, `meter_readings` partitioned `RANGE (ts)` by day (`PRIMARY KEY (id, ts)`), `meter_readings.session_id -> sessions.id` |
| `payment-service` | `payment_schema` | `payments`, `outbox_events` | `UNIQUE(idempotency_key)`, `UNIQUE(trace_id)` on `outbox_events`, JSONB payload |
| `ledger-service` | `ledger_schema` | `accounts`, `ledger_entries` | `UNIQUE(account_type, owner_id)`, `ledger_entries.account_id -> accounts.id`, `BEFORE UPDATE OR DELETE` immutability trigger, insert-only JPA entity & repository |
| `settlement-service` | `settlement_schema` | `payouts`, `outbox_events` | `UNIQUE(idempotency_key)`, `idx_payouts_operator_period` |
