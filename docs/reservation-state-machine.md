# Reservation State Machine & Anti-Double-Booking Design

## 1. State Machine Transition Table

All reservations start in `PENDING_PAYMENT` upon creation and advance strictly according to `ReservationStateMachine`. Any disallowed transition throws `IllegalReservationTransitionException` (`409 Conflict`).

| Current State | Allowed Target States | Holds Charger Slot? | Trigger / Reason | Outbox Topic |
| :--- | :--- | :--- | :--- | :--- |
| *(initial)* | `PENDING_PAYMENT` | Yes | Reservation initiated awaiting payment pre-auth | `reservation.created` |
| `PENDING_PAYMENT` | `CONFIRMED` | Yes | Payment pre-authorization succeeded | `reservation.confirmed` |
| `PENDING_PAYMENT` | `CANCELLED` | No (releases slot) | Driver cancels before confirmation | `reservation.cancelled` |
| `PENDING_PAYMENT` | `EXPIRED` | No (releases slot) | 3-minute payment hold expired | `reservation.expired` |
| `CONFIRMED` | `IN_PROGRESS` | Yes | Driver starts charging session | `reservation.started` |
| `CONFIRMED` | `CANCELLED` | No (releases slot) | Driver or operator cancels confirmed booking | `reservation.cancelled` |
| `CONFIRMED` | `NO_SHOW` | No (releases slot) | Grace period elapsed without starting session | `reservation.no_show` |
| `IN_PROGRESS` | `COMPLETED` | No (slot finished) | Session stopped / battery full / slot ended | `reservation.completed` |
| `COMPLETED` | *(none — terminal)* | No | Terminal completed state | — |
| `CANCELLED` | *(none — terminal)* | No | Terminal cancelled state | — |
| `EXPIRED` | *(none — terminal)* | No | Terminal expired state | — |
| `NO_SHOW` | *(none — terminal)* | No | Terminal no-show state | — |

---

## 2. Database Exclusion Constraint (`reservation_schema.reservations`)

Even if Redis locks fail or are bypassed, PostgreSQL enforces non-overlapping active time intervals per charger:

```sql
ALTER TABLE reservation_schema.reservations
    ADD CONSTRAINT chk_reservations_time_order CHECK (end_time > start_time),
    ADD CONSTRAINT no_overlapping_reservations
        EXCLUDE USING gist (
            charger_id WITH =,
            tsrange(start_time, end_time, '[)') WITH &&
        )
        WHERE (status IN ('PENDING_PAYMENT', 'CONFIRMED', 'IN_PROGRESS'));
```

- Active states (`PENDING_PAYMENT`, `CONFIRMED`, `IN_PROGRESS`) block overlapping time ranges on the same `charger_id`.
- Half-open `[)` ranges allow back-to-back bookings (`[10:00, 10:30)` and `[10:30, 11:00)`).
- Non-blocking states (`COMPLETED`, `CANCELLED`, `EXPIRED`, `NO_SHOW`) are excluded from the partial GiST index, freeing the slot for new reservations immediately on transition.

---

## 3. Audit Trail (`reservation_schema.reservation_transitions`)

Every creation and transition writes an immutable audit row recording:
- `reservation_id`
- `from_status` (`NULL` on initial creation, otherwise prior state)
- `to_status`
- `reason` (non-blank explanation)
- `actor`
- `transitioned_at` (`TIMESTAMP`)

---

## 4. Distributed Lock & Idempotency

- **Primary Lock (`SlotLockService`):** Redis `SET voltgrid:lock:charger:{chargerId}:{startIso}:{endIso} <ownerToken> NX EX 180` (3-minute TTL) with atomic Lua check-and-delete for owner-only release.
- **Database Fallback:** When Redis is unreachable, `SlotLockService` acquires a pessimistic row lock (`SELECT ... FROM reservation_schema.charger_lock_anchors WHERE charger_id = :chargerId FOR UPDATE`) inside the active transaction.
- **Idempotency (`reservation_schema.reservation_idempotency_keys`):** Identical `Idempotency-Key` + canonical `request_hash` replays the stored JSON response; mismatched payloads return `409 Conflict`.
