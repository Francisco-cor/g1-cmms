# ADR-007: Dual-Barrier Tenant Isolation with Forced RLS and Non-Owner Role

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F2

## Context

Application-only `WHERE tenant_id = ?` filtering fails catastrophically whenever a single native query, report, or ORM join forgets the predicate. Conversely, PostgreSQL RLS alone fails silently if the application connects as the table owner or a superuser (who bypass RLS unless `FORCE ROW LEVEL SECURITY` is set and the role lacks `BYPASSRLS`), or if a connection-pool `SET` statement leaks across pooled requests.

## Decision

We enforce **two independent barriers**:

1. **Application layer:** Every query explicitly scopes by `TenantContext.currentTenantId()`, backed by an authenticated principal.
2. **Database layer (PostgreSQL 17 RLS):**
   - Migrations execute under `g1_owner` (DDL owner).
   - Runtime application traffic connects as **`g1_app`** (`NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS`).
   - Every table containing `tenant_id` enables `ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY` with policies enforcing both `USING` and `WITH CHECK`:
     `tenant_id = NULLIF(current_setting('app.tenant_id', true), '')::uuid`.
   - Each database transaction binds the tenant via transaction-scoped `SELECT set_config('app.tenant_id', :tenantId, true)` (equivalent to `SET LOCAL`), which automatically clears upon commit or rollback so it can never bleed into the next pooled request.
   - When `app.tenant_id` is unset, `NULLIF` produces `NULL` and PostgreSQL denies all rows by default.

## Consequences

- **Positive:** Defense-in-depth; an omitted `WHERE` clause cannot leak another tenant's rows; verified automatically by both schema-inspection RLS tests and HTTP cross-tenant leak suites on every PR.
- **Negative / Cost:** Requires maintaining two DB roles (`g1_owner` for Flyway, `g1_app` for runtime) and explicit per-tenant transaction boundaries for background jobs.
