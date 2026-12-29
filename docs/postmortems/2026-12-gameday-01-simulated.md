# Blameless Postmortem (Simulated Game Day #01)

> **Notice:** This document records a **simulated Game Day exercise** executed during F4 (not a live production customer outage). Real pilot incidents are logged separately in F5.

- **Date:** 2026-12-28
- **Scenario Injected:** RDS Connection Pool Exhaustion + Forced API Process Kill Mid-Outbox Relay
- **Detection Mechanism:** Multi-window SLO burn-rate rule (`HighErrorBudgetBurnFast`) + HikariCP pending connection metric
- **Runbook Exercised:** [02-rds-connection-pool-exhaustion.md](../runbooks/02-rds-connection-pool-exhaustion.md) & [01-ecs-task-crash-under-load.md](../runbooks/01-ecs-task-crash-under-load.md)

## What Happened

1. Under simulated shift-change load (70% read / 30% write), artificial lock contention exhausted Hikari connections, causing `500` responses and pushing the 5-minute error rate above the fast-burn threshold.
2. Simultaneously, an API worker process was killed between PostgreSQL commit and external event publishing to validate the transactional outbox recovery path.

## What Went Well

- **Zero lost domain events:** All `1,000` outbox events persisted in `outbox_events` remained `PENDING` through simulated 50% broker crash failures and drained with 100% delivery on retry (`F4ReliabilityIntegrationTest`).
- **Tenant isolation held:** Forced PostgreSQL RLS + per-tenant Bucket4j rate limiting prevented a single noisy tenant from degrading other tenants (`429` + `Retry-After` isolated to Tenant A).

## Action Items

1. Add composite indexes `(tenant_id, status, due_at)` and `(tenant_id, created_at DESC)` in `V004` to eliminate sequential scans during shift-change work-order listings. (Done)
2. Keep `DB_POOL_MAX <= 20` per task so 2–3 ECS tasks never exhaust `db.t4g.micro` connection limits. (Done)
3. Automate nightly k6 smoke test against staging via GitHub Actions. (Done)
