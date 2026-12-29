# ADR-004: Inventory as an Immutable Movement Ledger with Conditional Atomic Updates

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F1

## Context

Spare-parts inventory in industrial plants suffers from race conditions (two technicians reserving the last bearing simultaneously) and audit disputes when stock is stored solely as a mutable integer column.

## Decision

We model inventory as a **dual structure**:

1. `stock_movements` is an **append-only immutable ledger** recording every `RECEIPT`, `ISSUE`, `ADJUST`, `RESERVE`, and `RELEASE` with `part_id`, `location_id`, `qty`, `work_order_id`, `actor`, and timestamp.
2. `stock_levels(part_id, location_id, qty, reserved)` is a materialized balance updated in the **same database transaction** using conditional atomic SQL statements:
   - Reserve: `UPDATE stock_levels SET reserved = reserved + :n WHERE tenant_id = :t AND part_id = :p AND location_id = :l AND (qty - reserved) >= :n`
   - Issue: `UPDATE stock_levels SET qty = qty - :n, reserved = GREATEST(0, reserved - :n) WHERE tenant_id = :t AND part_id = :p AND location_id = :l AND qty >= :n`
   - If the `UPDATE` affects `0` rows, the transaction fails with `409 Conflict` (insufficient available stock).

## Consequences

- **Positive:** Guarantees non-negative available stock under heavy concurrency without long-lived `SELECT ... FOR UPDATE` pessimistic locks or optimistic retry storms; full forensic auditability and balance reconstruction from `stock_movements`.
- **Negative / Cost:** Ledger table grows monotonically; requires periodic archiving/partitioning at multi-year scale.
- **Mitigation:** Partition `stock_movements` by time when volume warrants it; invariant guarded by 1,000-run concurrency test and jqwik property tests.
