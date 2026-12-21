# Kafka Topics, Transactional Outbox & Cache Invalidation

## 1. Shared Event Envelope Contract (`EventEnvelope`)

Every asynchronous domain event emitted onto Kafka uses `com.ev.charging.shared.model.EventEnvelope`:

```json
{
  "eventId": "f4c9d7e1-8f2a-4b23-a3a9-2f4b5e921b11",
  "eventType": "station.updated",
  "traceId": "trace-abc-123",
  "version": "1.0",
  "source": "station-service",
  "timestamp": "2026-12-21T08:00:00Z",
  "payload": {
    "stationId": 42,
    "operatorId": 7,
    "action": "STATION_UPDATED",
    "updatedAt": "2026-12-21T08:00:00Z"
  }
}
```

Consumers validate that `version` and `traceId` are non-blank and use `eventId` (falling back to record key/offset if absent) for idempotent deduplication.

---

## 2. Canonical Topic & DLQ Catalog (`KafkaTopics`)

| Domain Topic | Partitions | Partition Key | Cleanup | DLQ Topic | Producer | Primary Consumers |
| :--- | :---: | :--- | :--- | :--- | :--- | :--- |
| `station.updated` | 6 | `stationId` | `delete` | `station.updated.dlq` | `station-service` | All `station-service` instances (L1 cache invalidation) |
| `charger.status.updated` | 12 | `chargerId` | `compact` | `charger.status.updated.dlq` | `operator-adapter-service` | `availability-service`, `station-service` |
| `meter.values` | 12 | `sessionId` | `delete` | `meter.values.dlq` | `operator-adapter-service` | `session-service`, `billing-service` |
| `reservation.created` | 6 | `reservationId` | `delete` | `reservation.created.dlq` | `reservation-service` | `notification-service`, `availability-service` |
| `reservation.confirmed` | 6 | `reservationId` | `delete` | `reservation.confirmed.dlq` | `reservation-service` | `availability-service`, `notification-service` |
| `reservation.started` | 6 | `reservationId` | `delete` | `reservation.started.dlq` | `reservation-service` | `availability-service` |
| `reservation.completed` | 6 | `reservationId` | `delete` | `reservation.completed.dlq` | `reservation-service` | `availability-service`, `notification-service` |
| `reservation.cancelled` | 6 | `reservationId` | `delete` | `reservation.cancelled.dlq` | `reservation-service` | `availability-service`, `notification-service` |
| `reservation.expired` | 6 | `reservationId` | `delete` | `reservation.expired.dlq` | `reservation-service` | `availability-service`, `notification-service` |
| `reservation.no_show` | 6 | `reservationId` | `delete` | `reservation.no_show.dlq` | `reservation-service` | `availability-service`, `notification-service` |
| `session.started` | 6 | `sessionId` | `delete` | `session.started.dlq` | `session-service` | `billing-service`, `notification-service` |
| `session.completed` | 6 | `sessionId` | `delete` | `session.completed.dlq` | `session-service` | `billing-service`, `notification-service` |
| `payment.authorized` | 6 | `paymentId` | `delete` | `payment.authorized.dlq` | `payment-service` | `reservation-service`, `notification-service` |
| `payment.captured` | 6 | `paymentId` | `delete` | `payment.captured.dlq` | `payment-service` | `ledger-service`, `notification-service` |
| `payment.refunded` | 6 | `paymentId` | `delete` | `payment.refunded.dlq` | `payment-service` | `ledger-service`, `notification-service` |
| `payment.failed` | 6 | `paymentId` | `delete` | `payment.failed.dlq` | `payment-service` | `reservation-service`, `notification-service` |
| `billing.invoice.generated` | 6 | `sessionId` | `delete` | `billing.invoice.generated.dlq` | `billing-service` | `ledger-service`, `notification-service` |
| `ledger.entry.posted` | 6 | `txnId` | `delete` | `ledger.entry.posted.dlq` | `ledger-service` | Audit / Settlement |
| `settlement.ready` | 6 | `operatorId` | `delete` | `settlement.ready.dlq` | `settlement-service` | `payment-service` (payouts) |

---

## 3. Transactional Outbox Relay

1. Business state changes and `PENDING` rows in `<schema>.outbox_events` commit in the **same PostgreSQL ACID transaction**.
2. The Outbox Relay poller fetches due rows (`status = 'PENDING' AND next_attempt_at <= NOW()`) using `SELECT ... FOR UPDATE SKIP LOCKED` so multiple instances never double-pick a batch simultaneously.
3. Each event is published synchronously (`KafkaTemplate.send(topic, aggregateId, payload).get(...)`) with partition key = `aggregateId`.
4. **Crash / Outage Guarantees:**
   - **Broker down:** `send().get()` failure increments `retry_count`, computes exponential backoff for `next_attempt_at`, keeps `status = 'PENDING'` (up to max retries before marking `FAILED`), and publishes automatically once Kafka recovers.
   - **Crash before DB commit:** Business change and outbox row roll back atomically (no phantom events).
   - **Crash between save and publish (or after publish before `PUBLISHED` update):** Outbox row stays `PENDING`, relay publishes at-least-once on recovery, and downstream consumers deduplicate via `processed_events` (`(event_id, consumer_group)`) or Redis `SET NX`.

---

## 4. Consumer Retry, DLQ & Multi-Instance L1 Cache Invalidation

- **Retry & DLQ:** Spring Kafka `DefaultErrorHandler` + `DeadLetterPublishingRecoverer` retries transient/poison failures 3 times with exponential backoff before routing the record to `<topic>.dlq`.
- **L1 Cache Invalidation:** `station-service` publishes `station.updated` on station/charger/tariff/operator mutations. Each `station-service` instance consumes `station.updated` under a **unique per-instance consumer group** (`station-cache-invalidator-<instanceId>`), ensuring every instance clears its local Caffeine L1 cache within seconds.
