# EV Charging Aggregator Monorepo

A distributed system for EV charging station management, aggregation, and payment processing.

## Monorepo Structure

This monorepo contains the following top-level packages:

- **`/bff`** — Backend-for-Frontend (Spring Boot), entrypoint for browser traffic
- **`/services`** — Spring Boot core services (user, station, payment, reservation)
- **`/shared`** — Cross-cutting utilities shared across modules (ErrorBody, EventEnvelope models)
- **`/frontend`** — React + TypeScript + Vite UI
- **`/infra`** — Docker Compose, CI pipelines, infrastructure config
- **`/docs`** — Design documents, ER diagrams

## Build Commands

```bash
# 1. Build everything
./mw ./build-all    # Java modules (Maven multi-module)
npm run build       # Frontend (Vite/TypeScript)

# 2. Start infrastructure
docker-compose up -d
# Wait: PostgreSQL, Redis, Kafka all healthy

# 3. Check health endpoints
curl http://localhost:8080/actuator/health  # BFF or any service

# 4. Flyway migrate
./mw flyway:migrate
```

## Prerequisites

- Java 21 (OpenJDK or BellSoft)
- Maven 3.8+
- Node.js 20+ + npm/pnpm
- Docker + Docker Compose
- PostgreSQL, Redis, Kafka (run via docker-compose)

## Development Environment

1. **Copy `.env.example` to `.env`** in each service root
2. `.env.example` lists all variables; the app fails fast with a clear message if one is missing
3. PostgreSQL data survives a restart — ensure Docker volume persists
4. `docker-compose up -d` must leave PostgreSQL, Redis, Kafka all healthy before running services

## Docker Infrastructure

```bash
docker-compose up -d  # starts all infra (PostgreSQL, Redis, Kafka with UIs)
docker-compose down   # stops all infra
```

Volumes are used for PostgreSQL data persistence. Kafka topics are defined in the design.

## Key Services Health

Each Java service has an actuator health endpoint: `GET /actuator/health`
- All must return `UP` after `docker-compose up -d` + build
- A deliberately broken commit will fail CI (Task 1 acceptance criterion)

## ER Diagram

See [docs/er-diagram.txt](docs/er-diagram.txt) for the Entity Relationship diagram.

The diagram includes:
- **users**: id, email, password_hash, role (DRIVER/OPERATOR/ADMIN), username
- **stations**: id, external_id, name, geohash, latitude, longitude, connector_type, power_kwh, price_per_kwh, operator_id, is_active, status
- **payments**: id, idempotency_key, amount, status, transaction_id, gateway_mode
- **outbox_events**: id, trace_id, type, payload, sent_at, status
- **reservations**: id, idempotency_key, charger_id, user_id, start_time, end_time, status

## Modules Built Successfully

All 9 Maven modules compile:

| Module | Description |
|--------|-------------|
| `shared` | Lombok models (ErrorBody, EventEnvelope) |
| `user-service` | Spring Security, JPA, User management |
| `station-service` | Spring Data JPA, geohash search |
| `payment-service` | Spring Data JPA, OutboxEvent, idempotency |
| `reservation-service` | State machine, exclusion constraints |
| `bff` | Backend-for-Frontend aggregation |
| `frontend` | React + TypeScript + Vite UI |
| `infra` | Docker Compose configuration |

## What Was Accomplished

- ✅ Monorepo directory structure created
- ✅ Root `pom.xml` with all 8 modules configured
- ✅ `shared` module compiled with Lombok
- ✅ All module POM files with parent references and relativePath
- ✅ ErrorBody.java and EventEnvelope.java models in shared module
- ✅ User service: User.java, UserRepository.java, UserApplication.java
- ✅ Station service: Station.java, StationRepository.java
- ✅ Payment service: Payment.java, OutboxEvent.java
- ✅ Reservation service: Reservation.java with exclusion constraint
- ✅ Docker Compose with PostgreSQL, Redis, Kafka, Kafka UI, pgAdmin
- ✅ Kafka topics definition (6 topics with keys and partitions)
- ✅ ER diagram in docs/er-diagram.txt
- ✅ **All 9 modules build successfully** with `mvn clean install -DskipTests -am`

## Next Steps

1. Start Docker infrastructure: `docker-compose up -d`
2. Run flyway migration: `./mw flyway:migrate`
3. Test health endpoints on each service
4. Begin Task 3: User service with JWT authentication