# EV Charging Aggregator — AGENTS.md

This file contains repo-specific guidance for future OpenCode sessions. Read it before starting work.

## Monorepo Structure

The repo is a monorepo with these top-level packages (defined in the 20-Task Build Guide):

- **/bff** — Backend-for-Frontend (Spring Boot), entrypoint for browser traffic
- **/services** — Spring Boot core services (one module per service, shared module for error body & event envelope)
- **/frontend** — React + TypeScript + Vite UI
- **/shared** — Cross-cutting utilities shared across modules
- **/infra** — Docker Compose, CI pipelines, infrastructure config
- **/docs** — Design documents, ER diagrams, generated content

**Build commands** (one command per top-level section, as defined in Task 1):

- `./mw ./build-all` — builds every Java module (Maven multi-module)
- `npm run build` — builds the frontend (Vite/TypeScript)
- `docker-compose up -d` — starts PostgreSQL, Redis, Kafka + UIs

## Development Environment

### Prerequisites

- Java 21 (OpenJDK or BellSoft)
- Maven 3.8+ or Gradle
- Node.js 20+ + npm/pnpm
- Docker + Docker Compose
- PostgreSQL, Redis, Kafka (run via docker-compose)
- `azclivm` / Azure CLI for secret store access (Task 20)

### Environment Configuration

- Copy `.env.example` to `.env` in each service root
- `.env.example` lists **every** variable; the app **fails fast** with a clear message if one is missing
- PostgreSQL data survives a restart — ensure Docker volume persists
- `docker-compose up -d` must leave PostgreSQL, Redis, Kafka all healthy before running services

### Docker / Compose

- `docker-compose up -d` — starts all infra (PostgreSQL, Redis, Kafka with UIs)
- `docker-compose down` — stops all infra
- Volumes are used for PostgreSQL data persistence
- Kafka topics are defined in Task 9 from the design

### Service Entrypoints

Each Java service has an actuator health endpoint: `GET /actuator/health`
- All must return `UP` after `docker-compose up -d` + build
- A deliberately broken commit will fail CI (Task 1 acceptance criterion)

## Key Conventions (from the Build Guide)

### Database & Migrations

- **Flyway migrations** — separate schema per service, stored in `resources/db/migration/`
- **One command builds the full schema** on an empty database with keys, foreign keys, indexes
- An **ER diagram in /docs** must match the migrations
- `./mw flyway:migrate` migrates all modules

### User Service (Task 3)

- Roles: `DRIVER`, `OPERATOR`, `ADMIN`
- JWT access/refresh tokens: short-lived access, refresh via `/refresh`
- Passwords are **hashed, never returned** in any response
- Bad credentials or expired tokens → **401 with clear message**
- Drivers can add/edit/delete **only their own vehicles**; invalid connector types are rejected

### Station Service (Task 4)

- Geohash-based search by location, radius, connector, power, price
- **20,000 seeded chargers** — search over this set must be p95 < 300 ms
- Operator manages **only its own stations**
- Search result gap recorded in `/docs`

### Caching (Task 5)

- **L1: Caffeine** — for stations, tariffs, operator config
- **L2: Redis** — JSON serialisation for search results by geohash and filters
- Read path: **L1 → L2 → database**
- If Redis is stopped, reads fall back to database without errors
- 500 concurrent reads of one expired key cause **one database load** (tested)
- Hit ratio and misses appear in **Prometheus metrics**
- TTL jitter applied

### Payment Service (Task 6)

- Mock gateway supports: **success, failure, slow** modes switched by configuration
- **Every payment call requires an idempotency key** — repeats never double-charge
- Payment states stored; **no card data ever stored**
- Payment events written through **outbox table**

### Reservations (Task 7)

- **State machine**: PENDING_PAYMENT → CONFIRMED → IN_PROGRESS → COMPLETED / CANCELLED → EXPIRED → NO_SHOW
- **PostgreSQL exclusion constraint** on time ranges per charger
- **Redis slot lock**: 3 minute TTL, owner-only release, database row lock fallback
- **Idempotency-key storage** — same key returns same response; different body returns conflict

### Kafka (Task 9)

- Topics defined from the design with keys and partitions
- **Shared versioned event envelope** with trace ID
- **Retries with backoff**, DLQs
- **Polling outbox relay** — idempotent consumers
- Events: `station.updated`, `clear L1 entries`
- If Kafka is down, events stay in outbox and are sent on recovery
- **Crash between save and publish never loses or invents an event** (tested)
- Duplicates handled safely

### BFF (Task 15–16)

- Browser **never holds a raw token** in JavaScript-readable storage (HttpOnly cookies only)
- Protected routes return **401 without a session**
- Downstream services receive a **trusted token and trace ID**
- Parallel aggregation of Station, Availability, Pricing calls into one flattened UI-shaped response
- SSE delivers updates **at least every 30 seconds** without polling
- Rate limiting: Redis token bucket, normalised errors, 429 with Retry-After

### Frontend (Task 17–18)

- **React + TypeScript + Vite**
- **TanStack Query** for data fetching
- **Vitest** for unit tests
- `npm run build` must have **no TypeScript errors**
- Unauthenticated users go to login; expired sessions get a clear message
- Map shows nearby stations with connector, power, availability filters
- Loading, empty and error states handled at mobile and desktop widths

### Observability (Task 19)

- **OpenTelemetry tracing** across BFF, services, and Kafka
- **Prometheus + Grafana** dashboards and alerts
- Alerts fire for: lag, DLQ growth, ledger imbalance, payment failures
- TestContainers integration tests, contract tests, end-to-end tests, k6 load tests
- **500 concurrent bookings for one slot give exactly one winner**
- Failure drills: stop Redis, stop Kafka, slow simulator — must match design document

### Testing Quirks

- **Testcontainers** used for integration tests (PostgreSQL, Redis, Kafka)
- **500 concurrent bookings** for one slot give exactly one winner (tested)
- **Duplicate readings** do not corrupt totals — out-of-order handling required
- **Schema evolutions** must not break backward compatibility
- k6 load tests must confirm p95 targets or list gaps

### Known Gotchas

- **Caffeine L1 + Redis L2 cache**: read path order matters; missing L1 does not skip to L2 incorrectly
- **Flyway baseline**: if running from an existing schema, set baseline on first run; otherwise migration order matters
- **Kafka topic creation**: topics must exist before first consumer; Task 9 creates them from design
- **Redis data persistence**: RDB/AOF config in docker-compose; losing data requires re-seeding
- **Java 21 module path**: modules in `/services` must resolve with the `shared` module for error envelope

## High-Value Scripts (verify these work first)

```bash
# 1. Build everything
./mw ./build-all    # Java modules
npm run build       # Frontend

# 2. Start infra
docker-compose up -d
# wait: postgres, redis, kafka all healthy

# 3. Run smoke test — check health endpoints
curl http://localhost:8080/actuator/health  # BFF or any service

# 4. Run a single service test
# e.g., from a service module ./mw test

# 5. Run flyway baseline+migrate
./mw flyway:migrate
```

## What to Check Before First Session

- [ ] `.env.example` exists and lists all variables
- [ ] `docker-compose up -d` leaves all infra healthy
- [ ] `./mw ./build-all` completes without error
- [ ] `npm run build` completes without TypeScript errors
- [ ] CI pipeline is green (empty repo; a broken commit should fail it — Task 1)
- [ ] ER diagram in `/docs` is drawn or pending (Task 4 acceptance criterion)