# EV Charging Aggregator: 20-Task Build Guide

The 50-task plan condensed into 20 tasks. Each task is sized for one agentic coding session: one focused outcome, a runnable result at the end, and 3 acceptance criteria. Stack: React/TypeScript UI, Spring Boot BFF, Spring Boot core services (JPA), PostgreSQL, Redis (L2), Caffeine (L1), Kafka.

## How to Use This Document

- Work top to bottom. Each task depends only on earlier tasks, so the project stays runnable.
- Give the agent the task title, description and acceptance criteria as the definition of done. Start each session by telling it which tasks are already complete.
- A task is done only when every box is true. Commit after each task and paste the criteria into the PR.
- The "Covers" line shows which original tasks were merged.

| Level | Topic | Tasks |
| --- | --- | --- |
| 0 | Foundations | 1 |
| 1 | Data, identity, stations | 2 to 4 |
| 2 | Caching, availability, payments | 5 to 6 |
| 3 | Reservations | 7 to 8 |
| 4 | Kafka, operators, sessions | 9 to 11 |
| 5 | Pricing, billing, money | 12 to 14 |
| 6 | BFF | 15 to 16 |
| 7 | Frontend | 17 to 18 |
| 8 | Observability, testing, delivery | 19 to 20 |

## Level 0: Foundations

### Task 1: Repository, backend skeleton, infrastructure and CI

Covers original tasks 1, 2, 4, 5. Create the monorepo (/bff, /services, /frontend, /shared, /infra, /docs), a Java 21 multi-module Maven or Gradle build (BFF, one module per core service, shared module for error body and event envelope), a Docker Compose file for PostgreSQL, Redis, Kafka with UI, typed environment configuration, linters and a CI pipeline.

Acceptance criteria:

- [ ] One command builds every module, one command starts PostgreSQL, Redis and Kafka healthy, and each service answers /actuator/health.
- [ ] .env.example lists every variable, the app fails fast with a clear message if one is missing, and PostgreSQL data survives a restart.
- [ ] CI runs build, lint (Spotless or Checkstyle) and tests on every PR, and a deliberately broken commit fails it.

## Level 1: Data, Identity and Stations

### Task 2: Database schema, migrations and JPA entities

Covers original tasks 6, 7. Write Flyway migrations (separate schema per service) for users, vehicles, operators, stations, chargers, tariffs, reservations, sessions, payments, ledger\_entries, accounts, payouts, outbox\_events and meter\_readings (daily partitions). Add JPA entities and repositories, with @Version on reservations and sessions.

Acceptance criteria:

- [ ] Migrations build the full schema on an empty database with keys, foreign keys and indexes, and an ER diagram in /docs matches them.
- [ ] An integration test (Testcontainers) saves and reads every entity, and a test proves optimistic locking rejects a stale update.
- [ ] ledger\_entries has no update or delete path in code, and each service touches only its own tables.

### Task 3: User Service with authentication, roles and vehicles

Covers original tasks 8, 9. Registration, login, hashed passwords, short-lived JWT access and refresh tokens, DRIVER, OPERATOR and ADMIN roles, and vehicle profiles with a fixed connector-type list.

Acceptance criteria:

- [ ] A user can register and log in and receives an expiring signed token. Passwords are hashed and never returned, and bad credentials or expired tokens give a clear 401.
- [ ] Role checks block drivers from operator and admin endpoints (tested).
- [ ] A driver can add, edit and delete only their own vehicles, and invalid connector types are rejected.

### Task 4: Station Service with CRUD and geo search

Covers original tasks 10, 11. Operators, stations, chargers, connectors and tariffs with CRUD, ownership rules, validation, the standard error body, and geohash-based search by location, radius, connector, power and price. Seed 20,000 chargers.

Acceptance criteria:

- [ ] An operator manages only its own stations, and station detail returns chargers, connectors and the active tariff.
- [ ] Search returns only stations inside the radius sorted by distance, and filters are verified against seed data.
- [ ] Search over 20,000 seeded chargers is measured against the p95 under 300 ms target, and the result or gap is recorded in /docs.

## Level 2: Caching, Availability and Payments

### Task 5: L1 and L2 caching with the Availability Service

Covers original tasks 12, 13, 14, 16. Add Caffeine (L1) for stations, tariffs and operator config, and Redis (L2) with JSON serialisation for search results by geohash and filters. Read path is L1, L2, database. Add single-flight stampede protection, TTL jitter and cache metrics. Build the Availability Service: live status and free slots in Redis, batch endpoint GET /availability?chargerIds=, statuses expire to UNKNOWN.

Acceptance criteria:

- [ ] Repeated reads are served from cache (hit counter shown), search results expire in 30 to 60 seconds, and if Redis is stopped reads fall back to the database without errors.
- [ ] 500 concurrent reads of one expired key cause one database load (tested), jitter is applied, and hit ratio and misses appear in Prometheus metrics.
- [ ] The batch availability endpoint returns many chargers in one call, un-refreshed status becomes UNKNOWN, and a local test handles 1,000 status updates per second.

### Task 6: Payment Service with a mock gateway

Covers original tasks 24, 25 (real gateway is added in Task 14). Pre-authorise, capture, refund and status endpoints behind a gateway interface, with a mock implementation.

Acceptance criteria:

- [ ] The mock supports success, failure and slow modes switched by configuration.
- [ ] Every payment call requires an idempotency key and repeats never double charge.
- [ ] Payment states are stored, no card data is ever stored, and the service writes payment events through the outbox table.

## Level 3: Reservations

### Task 7: Reservation core: state machine, database guard, lock and idempotency

Covers original tasks 17, 18, 19, 20. Implement the state machine (PENDING\_PAYMENT, CONFIRMED, IN\_PROGRESS, COMPLETED, CANCELLED, EXPIRED, NO\_SHOW), a PostgreSQL exclusion constraint on time ranges per charger, the Redis slot lock service (3 minute TTL, owner-only release, database row lock fallback) and idempotency-key storage.

Acceptance criteria:

- [ ] Every allowed transition works, illegal ones throw (unit tested), each transition is stored with timestamp and reason, and the table is documented in /docs.
- [ ] Two overlapping active reservations fail at the database even with cache and locks off, while cancelled and expired ones do not block new bookings.
- [ ] Only one of many concurrent callers gets a lock, a crashed owner's lock expires, and the same Idempotency-Key returns the same response (a different body returns a conflict).

### Task 8: Create-reservation flow, scheduler and cancellation

Covers original tasks 21, 22, 23. Combine lock, database check, pending reservation, payment pre-auth and confirmation. Add ShedLock-based jobs for 3 minute expiry and no-show after the grace period, plus cancellation with a cutoff-based refund policy.

Acceptance criteria:

- [ ] A successful booking ends CONFIRMED, a payment failure or timeout ends EXPIRED and frees the slot, and 200 simultaneous requests for one slot give exactly one confirmed reservation.
- [ ] Expiry and no-show jobs run once with two instances running, and each releases the slot and writes an event.
- [ ] Cancelling before the cutoff refunds fully, after it refunds the policy amount, and cancelling a completed or cancelled reservation is rejected.

## Level 4: Kafka, Operators and Sessions

### Task 9: Kafka topics, transactional outbox and cache invalidation

Covers original tasks 15, 31, 32. Create the topics from the design with keys and partitions, a shared versioned event envelope with trace ID, retries with backoff, DLQs, a polling outbox relay and idempotent consumers. Publish station.updated and clear L1 entries on every instance.

Acceptance criteria:

- [ ] A failing message is retried and then lands in the DLQ, and all events carry a version and trace ID.
- [ ] If Kafka is down events stay in the outbox and are sent on recovery, and a crash between save and publish never loses or invents an event (tested). Duplicates are handled safely.
- [ ] Updating a station on one instance clears the L1 entry on a second instance within seconds, covered by a test.

### Task 10: Operator adapter, simulator and per-operator resilience

Covers original tasks 33, 37 (OCPP 1.6J adapter, original task 34, is optional stretch after Task 20). Define the OperatorAdapter interface, build an operator simulator publishing status and meter events and accepting start and stop, and wrap each adapter in Resilience4j timeout, circuit breaker and bulkhead. Availability Service consumes charger.status.updated.

Acceptance criteria:

- [ ] The simulator models at least 100 chargers with changing status, and start or stop succeeds or fails by configuration.
- [ ] A slow or failing operator opens its own circuit without slowing others (tested), its chargers show UNKNOWN, and breaker state is in metrics.
- [ ] A status change in the simulator appears in availability results within seconds.

### Task 11: Session Service and meter stream ingestion

Covers original tasks 35, 36. Start and stop within a valid reservation window through the adapter, session states (STARTING, CHARGING, COMPLETED), a reconciler for stuck STARTING sessions, and meter value ingestion into partitioned storage with latest values in Redis.

Acceptance criteria:

- [ ] A session starts only inside a valid reservation window, commands are confirmed by an event, and a stuck STARTING session is fixed or failed after a timeout.
- [ ] Readings are stored in order per session, daily partitions are created automatically, and out-of-order or duplicate readings do not corrupt totals.
- [ ] Latest energy, power and cost so far are readable within 2 seconds of a reading.

## Level 5: Pricing, Billing and Money

### Task 12: Pricing and billing

Covers original tasks 26, 27. Flat, time-of-day and surge pricing strategies with a capped multiplier, a quote saved with the reservation, and the billing calculation (energy, idle fee, tax, commission, operator share) with invoice record and PDF.

Acceptance criteria:

- [ ] Each strategy has unit tests, surge is capped by configuration, and the saved quote is the price charged.
- [ ] Billing matches hand-calculated results for at least five scenarios, using BigDecimal with a fixed rounding rule.
- [ ] Each completed session produces an invoice record and PDF, and a billing.invoice.generated event.

### Task 13: Double-entry ledger, settlement and reconciliation

Covers original tasks 28, 29, 30. Balanced ledger entries for payment, commission, tax and refund, a settlement job that creates payouts by operator and period, and a reconciliation job comparing payments, reservations and sessions.

Acceptance criteria:

- [ ] Debits equal credits per transaction ID (enforced and tested), corrections use reversing entries, and a scheduled check reports any imbalance.
- [ ] A settlement run for a seeded period gives correct payouts per operator, running it twice creates no duplicates, and each payout links to its sessions and ledger entries.
- [ ] Reconciliation flags or fixes a captured payment with no reservation update and flags a confirmed reservation with no payment, with a report and an alert above a threshold.

### Task 14: Notification Service and real payment gateway

Covers original tasks 25, 38. Consume events to send push, SMS and email from templates, and add Razorpay or Cashfree in test mode behind the existing gateway interface with signed webhooks.

Acceptance criteria:

- [ ] Reservation confirmed, expiring soon, charging complete and receipt messages are sent from events, duplicates send once, and provider failures retry then log without blocking others.
- [ ] Test-mode pre-authorisation, capture and refund work end to end.
- [ ] Webhooks with an invalid signature are rejected, and retried or out-of-order webhooks do not break payment state.

## Level 6: BFF

### Task 15: BFF with authentication and station aggregation

Covers original tasks 39, 40. Start the BFF, log in through the User Service with tokens in HttpOnly cookies, pass an internal token and trace ID downstream, and aggregate Station, Availability and Pricing calls in parallel into one flattened, UI-shaped response.

Acceptance criteria:

- [ ] The browser never holds a raw token in JavaScript-readable storage, protected routes return 401 without a session, and services receive a trusted token and trace ID.
- [ ] One BFF call returns stations with live status and price, and if availability fails the response still returns with UNKNOWN.
- [ ] Each downstream call has its own timeout and total time stays within the target (measured).

### Task 16: BFF endpoints, SSE streaming and rate limiting

Covers original tasks 41, 42, 43. Expose reservation, cancel, session start and stop, history and operator dashboard endpoints, stream live meter data over SSE, and add Redis token bucket rate limiting with normalised errors.

Acceptance criteria:

- [ ] All endpoints in the design exist with validation and the standard error body, POST endpoints require Idempotency-Key, and drivers and operators see only their own data (tested).
- [ ] SSE delivers updates at least every 30 seconds without polling, closes at session end or logout, and 1,000 simultaneous streams run in a load test without errors.
- [ ] Exceeding limits returns 429 with Retry-After, limits are configurable per route group, and no internal details or service names leak in errors.

## Level 7: Frontend

### Task 17: Frontend foundation, authentication, map search and station detail

Covers original tasks 3, 44, 45. React with TypeScript and Vite, router, TanStack Query, UI library, Vitest, app shell, login and registration, route guards, map search with filters and the station detail page.

Acceptance criteria:

- [ ] npm run build has no TypeScript errors, a sample Vitest test passes, and unauthenticated users go to login while expired sessions return with a clear message.
- [ ] The map shows nearby stations with connector, power and availability filters, and station detail shows each charger's status, price and next free slot.
- [ ] Loading, empty and error states are handled, and layouts work at mobile and desktop widths.

### Task 18: Booking flow, live session, history and operator dashboard

Covers original tasks 46, 47. Slot selection, deposit payment and confirmation, live charging screen over SSE, history with invoice downloads and a role-restricted operator dashboard.

Acceptance criteria:

- [ ] A driver completes booking from slot choice to confirmation with test payment, a taken slot shows a clear message with alternatives, and double-clicking pay never creates two bookings.
- [ ] The live screen updates energy, power and cost without refresh and stops cleanly at the end.
- [ ] History lists sessions with downloadable invoices, and the operator dashboard shows stations, session counts and payouts to operators only.

## Level 8: Observability, Testing and Delivery

### Task 19: Observability and the test and failure-drill suite

Covers original tasks 48, 49. OpenTelemetry tracing across BFF, services and Kafka, Prometheus and Grafana dashboards and alerts, plus unit, Testcontainers integration, contract, end-to-end and k6 load tests and failure drills.

Acceptance criteria:

- [ ] One reservation is followed as a single trace through BFF, services and Kafka, dashboards show latency, reservation success rate, cache hit ratio and consumer lag, and alerts fire for lag, DLQ growth, ledger imbalance and payment failures.
- [ ] 500 concurrent bookings for one slot give exactly one winner, and drills that stop Redis, stop Kafka and slow the simulator match the failure-handling table in the design document.
- [ ] The full suite is green in CI and a k6 report confirms the p95 targets or lists the gaps.

### Task 20: Hardening, deployment and demo

Covers original task 50. Secrets from a secret store, image vulnerability scanning, authenticated service-to-service calls, one-command deployment and a scripted demo with final documentation.

Acceptance criteria:

- [ ] Secrets come from a secret store, images pass a vulnerability scan, and service-to-service calls are authenticated.
- [ ] One documented command deploys the full stack and runs the demo (search, reserve, charge, pay, settle) using the simulator.
- [ ] README, API docs, architecture diagram and a checklist mapping every design requirement to a completed task are in /docs.

## Optional Stretch After Task 20

- OCPP 1.6J adapter tested against SteVe or CitrineOS (original task 34).
- Move the polling outbox to Debezium, add TimescaleDB for meter data, and add Kubernetes manifests.
