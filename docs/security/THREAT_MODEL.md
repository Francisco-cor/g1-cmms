# STRIDE Threat Model — G1 CMMS + G2 AI Companion

- **Scope:** Browser SPA / PWA, Spring Boot 4 BFF & API (`G1`), Keycloak 26 Organizations, PostgreSQL 17 (Pool + Silo tiers), S3 Attachments, Transactional Outbox (SNS → SQS), and `G2` AI Assistant Service.
- **Last Updated:** 2026-12-28 (Phase F6)

## Trust Boundaries

1. **TB-1 (Internet → ALB):** Untrusted browser / mobile PWA traffic terminated with TLS 1.3 at ALB.
2. **TB-2 (BFF ↔ Keycloak 26):** OIDC authorization code flow; tokens stay server-side.
3. **TB-3 (API → PostgreSQL 17):** Runtime `g1_app` non-owner connection crossing into RLS-enforced multi-tenant storage (and `SILO` dedicated DBs).
4. **TB-4 (G1 ↔ G2 Async & Sync):** One-way CloudEvents via SNS → SQS and narrow `POST /api/v1/work-orders/{id}/suggestions` callback using `suggestions:write` service scope.

## STRIDE Analysis

| Category | Threat Scenario | Impact | Existing Mitigations | Verification / Evidence |
|---|---|---|---|---|
| **S — Spoofing** | XSS steals OAuth token from browser `localStorage` | High | BFF pattern (ADR-009): zero tokens in JS; `HttpOnly; Secure; SameSite=Lax` cookie backed by Spring Session JDBC | `SecurityConfig.java`, `AuthController.java` |
| **S — Spoofing** | User spoofs `X-Tenant-Id` header or JSON `tenantId` to access another plant | Critical | Tenant identity derived exclusively from verified `G1Principal` (ADR-010); user-supplied `tenantId` ignored | `TenantPrincipalFilter.java`, `CrossTenantLeakTest.java` |
| **T — Tampering** | Forged cross-site state transition on open BFF session | High | Synchronizer CSRF token (`CookieCsrfTokenRepository` + `X-XSRF-TOKEN`) on all mutating endpoints | `SecurityConfig.java`, `frontend/src/api/client.ts` |
| **T — Tampering** | Concurrent lost update or double-spend of spare parts | High | ETag/`If-Match` optimistic locking (412) + conditional atomic SQL ledger (`WHERE qty - reserved >= :n`) | `F1DomainIntegrationTest`, `InventoryConcurrencyTest` (1,000x) |
| **R — Repudiation** | Technician denies closing work order or altering stock | Medium | Append-only `work_order_events`, immutable `stock_movements`, and append-only `audit_log` | `V002`, `V003`, `AuditService.java` |
| **I — Information Disclosure** | Missing `WHERE tenant_id = ?` in a query or native report leaks cross-tenant data | Critical | Forced PostgreSQL 17 RLS (`FORCE ROW LEVEL SECURITY`) under non-owner `g1_app` (`NOBYPASSRLS`) + transaction-local `set_config('app.tenant_id', ?, true)` | `RlsCoverageAndEnforcementTest`, `CrossTenantLeakTest`, `PoolAndSiloIsolationTest` |
| **I — Information Disclosure** | Cross-tenant ID oracle via `403` vs `404` responses | Medium | Cross-tenant lookups consistently return `404 Not Found` | `CrossTenantLeakTest.java` |
| **D — Denial of Service** | Noisy tenant saturates HikariCP / RDS or spams AI suggestions | High | Per-tenant Bucket4j token bucket (`429` + `Retry-After`), `DB_POOL_MAX <= 20`, monthly quotas, and Silo isolation tier | `TenantRateLimitFilter`, `F4ReliabilityIntegrationTest`, `MeteringAndLifecycleController` |
| **E — Elevation of Privilege** | Compromised `G2` service account tries to close work orders or issue spare parts | Critical | `SERVICE_G2` role / `suggestions:write` scope restricted strictly to `POST /work-orders/{id}/suggestions`; human acceptance required | `SuggestionController.java`, `F6SeniorPlatformIntegrationTest` |
| **E — Elevation of Privilege** | Technician modifies unassigned work orders or approves/closes own work | Medium | `@PreAuthorize` + domain-level checks in `WorkOrderService` + 45-case CSV permission matrix | `RbacPermissionMatrixTest.java`, `rbac-matrix.csv` |
