# ADR-003: Explicit Work-Order State Machine with Command Transitions

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F1

## Context

Allowing arbitrary `PATCH /work-orders/{id} { "status": "CLOSED" }` mutations permits illegal lifecycle jumps (e.g., closing an uncompleted work order without recording `completed_at` or downtime) and erases audit context.

## Decision

Work order lifecycle transitions are modeled as an **explicit finite-state machine** driven by command endpoints:

```text
REQUESTED → APPROVED → SCHEDULED → IN_PROGRESS ⇄ ON_HOLD(PARTS | ACCESS) → COMPLETED → CLOSED
                                    (CANCELLED allowed from any state prior to COMPLETED)
```

- Clients invoke `POST /api/v1/work-orders/{id}/transitions` with `{ "to": "...", "holdReason": "...", "note": "...", "downtimeMin": ... }`.
- Every transition validates preconditions (e.g., `ON_HOLD` requires a `holdReason` in `{PARTS, ACCESS}`; `COMPLETED` stamps `completed_at`; `CLOSED` requires `COMPLETED`).
- Invalid transitions return `409 Conflict` formatted as **RFC 9457 Problem Details**.
- Every valid transition appends an immutable row to `work_order_events`.

## Consequences

- **Positive:** Domain invariants are enforceable via unit and property-based tests (jqwik); full timeline auditability for MTTR calculations and compliance.
- **Negative / Cost:** Slightly more verbose client integration than generic PATCH.
- **Mitigation:** Typed OpenAPI client exposes `transitionWorkOrder()` cleanly.
