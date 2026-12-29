# Runbook 02: RDS PostgreSQL Connection Pool Exhaustion

- **Triggering Alert:** `HighErrorBudgetBurnFast` + `hikaricp_connections_pending > 0` for 2m or `SQLTransientConnectionException: Connection is not available`.

## 1. Triage

1. Inspect Hikari metrics (`hikaricp_connections_active`, `hikaricp_connections_pending`) and active PostgreSQL sessions:
   ```sql
   SELECT state, wait_event_type, wait_event, count(*)
   FROM pg_stat_activity
   WHERE datname = 'g1_cmms'
   GROUP BY 1, 2, 3 ORDER BY 4 DESC;
   ```
2. Identify long-running or idle-in-transaction queries holding locks:
   ```sql
   SELECT pid, usename, state, now() - query_start AS duration, left(query, 120)
   FROM pg_stat_activity
   WHERE state <> 'idle' ORDER BY duration DESC LIMIT 10;
   ```

## 2. Immediate Mitigation

1. Terminate runaway queries (> 60s) safely with `SELECT pg_cancel_backend(pid);` (escalate to `pg_terminate_backend(pid)` only if cancel is ignored).
2. Check for noisy-neighbor tenant traffic in API logs; tighten per-tenant Bucket4j limit if a single tenant is saturating the pool.
3. Verify `DB_POOL_MAX` per ECS task leaves headroom on `db.t4g.micro` (`max_connections` ≈ 80–100; e.g., 2 tasks × 20 = 40 + Keycloak 10 + admin reserve).

## 3. Verification

- `hikaricp_connections_pending` returns to `0`, p95 GET latency drops below `300ms`.
