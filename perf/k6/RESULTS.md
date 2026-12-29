# k6 Load Test Results (F4 & E3)

> **Environment:** Local benchmark on Apple Silicon (`darwin/arm64`), OpenJDK 25.0.5.1 LTS, Spring Boot 4.2.1 (`bootJar`), PostgreSQL 17.12 (`g1_app` non-owner role + `FORCE ROW LEVEL SECURITY`), k6 `v2.4.0`.
> **Scope Notice (Golden Rule):** All figures below are verified local runs against the compiled `bootJar` and local PostgreSQL 17.12. Multi-AZ AWS ECS + RDS staging numbers require deploying `infra/terraform/environments/staging`.

---

## 1. Authenticated Business Shift-Change Workload (E3 — 70% Read / 30% Write with Forced RLS)

- **Script:** [business-shift-change.js](./business-shift-change.js)
- **Dataset:** 40 hierarchical assets, 5 spare parts, 6 PM plans, 36 baseline work orders (`DemoPlantSeeder`) → **3,213 total work orders** persisted during load test.
- **Workload Mix:**
  - **70% Reads:** `GET /api/v1/assets`, `GET /api/v1/work-orders`, `GET /api/v1/reports/kpis`, `GET /api/v1/parts`
  - **30% Writes:** `POST /api/v1/work-orders` (with `Idempotency-Key` + transactional `outbox_events` insert) + `POST /api/v1/work-orders/{id}/transitions` (`APPROVED` + `work_order_events` + `audit_log`)
- **Profile:** `ramping-vus` (5 → 20 → 30 VUs over 30s)

### Measured Results (2026-12-29)

| Metric | Measured Value | SLO Target | Status |
|---|---:|---:|:---:|
| Total Business HTTP Requests | **13,755** (`457.27 req/s`) | — | ✓ |
| Data Transferred | **316 MB** (`11 MB/s`) | — | ✓ |
| Failed Requests (`http_req_failed`) | **0 / 13,755 (`0.00%`)** | `< 0.50%` (99.5% avail.) | ✓ |
| **GET Latency** (`avg` / `p50` / **`p95`** / `max`) | `2.87 ms` / `2.16 ms` / **`6.87 ms`** / `64.74 ms` | `p95 < 300 ms` | ✓ |
| **POST Latency** (`avg` / `p50` / **`p95`** / `max`) | `4.30 ms` / `3.64 ms` / **`8.02 ms`** / `79.30 ms` | `p95 < 500 ms` | ✓ |
| Overall `http_req_duration` `p95` | **`7.44 ms`** | — | ✓ |

### PostgreSQL 17 Query Plan Verification (`EXPLAIN (ANALYZE, BUFFERS)` as `g1_app` under Forced RLS)

Executed over **3,213 rows** in `work_orders` with `set_config('app.tenant_id', ..., true)`:

```text
Limit  (cost=11.38..11.39 rows=2 width=270) (actual time=1.265..1.283 rows=200 loops=1)
  ->  Sort  (Sort Key: created_at DESC, Sort Method: top-N heapsort Memory: 76kB)
        ->  Result
              One-Time Filter: ((NULLIF(current_setting('app.tenant_id', true), ''))::uuid = '00000000-0000-0000-0000-000000000099'::uuid)
              ->  Bitmap Heap Scan on work_orders (actual time=0.103..0.454 rows=3213 loops=1)
                    ->  Bitmap Index Scan on idx_work_orders_tenant_created (actual time=0.094..0.094 rows=3215 loops=1)
Planning Time: 0.074 ms
Execution Time: 1.298 ms
```

> **Key architectural takeaway:** Because `g1_current_tenant()` is marked `STABLE`, PostgreSQL 17 hoists the RLS policy evaluation into a single **`One-Time Filter`** and uses the composite index `idx_work_orders_tenant_created` (`V004`) rather than re-evaluating `current_setting()` per row.

---

## 2. Baseline Actuator Health/Info Load Test (F4)

- **Script:** [shift-change-load.js](./shift-change-load.js) (`ramping-vus` up to 50 VUs over 40s)
- **Measured (2026-12-28):** `21,818` requests (`544.92 req/s`), `0.00%` error rate, `p50 = 1.17 ms`, `p95 = 5.84 ms`, `max = 63.85 ms`.
