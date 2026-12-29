# k6 Load Test Results (F4)

> **Environment:** Local benchmark on Apple Silicon (`darwin/arm64`), OpenJDK 25.0.5.1 LTS, Spring Boot 4.2.1 (`bootJar`), PostgreSQL 17.12 (`g1_app` non-owner role + forced RLS), k6 `v2.4.0`.
> **Scope Notice (Golden Rule):** This records a verified local run (`perf/k6/shift-change-load.js`) against `/actuator/health` and `/actuator/info` with DB health checks active. Full 100-tenant / 500-VU AWS ECS + RDS staging benchmarks require deploying `infra/terraform/environments/staging`.

## Run Summary (2026-12-28)

- **Profile:** `ramping-vus` (5 → 25 → 50 VUs over 40s)
- **Total Requests:** `21,818` (`544.92 req/s`)
- **Failed Requests:** `0 / 21,818` (`0.00%`, threshold `< 0.5%` ✓)
- **Latency (`http_req_duration`):**
  - `min`: `0.106 ms`
  - `med (p50)`: `1.17 ms`
  - `avg`: `1.83 ms`
  - `p(90)`: `4.13 ms`
  - `p(95)`: `5.84 ms` (GET SLO `< 300 ms` ✓)
  - `max`: `63.85 ms`

## Query Optimization Applied in `V004`

To prevent sequential scans during shift-change work-order dashboard bursts across multi-tenant datasets, `V004__f4_outbox_idempotency_shedlock_indexes.sql` adds composite tenant-leading indexes:
- `idx_work_orders_tenant_status_due ON work_orders(tenant_id, status, due_at)`
- `idx_work_orders_tenant_created ON work_orders(tenant_id, created_at DESC)`
- `idx_outbox_pending ON outbox_events(tenant_id, status, created_at) WHERE status = 'PENDING'`
