# G1 CMMS — Next-Level Production Hardening & v2.0 Implementation Plan (`N1` → `N4`)

> **Baseline:** `v1.0.0-rc1` (Spring Boot 4.2.1 · Java 25 LTS · Spring Modulith 2.2.0 · PostgreSQL 17 Forced RLS · React 19 + Vite 6 · Terraform AWS ECS Fargate)  
> **Goal:** Close every production-readiness gap identified in the `v1.0.0-rc1` code audit, replace simulated/stubbed adapters with real cloud and field integrations, elevate the React SPA into a true offline-capable industrial PWA, and establish full-stack observability, supply-chain security, and v2.0 CMMS product differentiators.  
> **Golden Rule:** Every claim, benchmark, mutation score, and coverage target must remain backed by executable tests or reproducible scripts in this repository.

---

## 1. Executive Audit Summary (`v1.0.0-rc1` Baseline Findings)

While `v1.0.0-rc1` demonstrates strong engineering fundamentals (`93.27%` JaCoCo line coverage, `94%` PITest domain mutation score, `0` Error Prone / NullAway warnings, `100%` PostgreSQL 17 `FORCE ROW LEVEL SECURITY` coverage, and 65/65 RBAC matrix tests), a line-by-line audit uncovered concrete defects and gaps that prevent clean real-world deployment:

| ID | Severity | Area | Verified Evidence in `v1.0.0-rc1` | Target Phase |
|---|---|---|---|---|
| **AUD-01** | **P0** | Security / Keycloak | `SecurityConfig.java` enables `oauth2Login` & `jwt` without mapping Keycloak `realm_access.roles` into `ROLE_*` authorities (real OIDC users fall back to `Role.VIEWER`) and omits Spring Security's SPA CSRF handler (`CsrfTokenRequestAttributeHandler`). | `N1` |
| **AUD-02** | **P0** | Security / Network | `SecurityConfig.java` permits `/actuator/prometheus` publicly and `infra/terraform/modules/alb/main.tf` forwards all `/*` traffic to the API target group, exposing Prometheus metrics to the public internet. | `N1` |
| **AUD-03** | **P0** | Offline PWA / CSRF | `frontend/src/offline/offlineQueue.ts` omits `X-XSRF-TOKEN` on `POST` flushes, causing `403 Forbidden` loops whenever CSRF protection is active. | `N1` |
| **AUD-04** | **P0** | Multi-Tenancy Bug | `TenantFeatureFlagService.setFlagForTenant()` replaces the flag's `contextEvaluator` globally in `InMemoryProvider`, clobbering all other tenants' overrides and resetting the default to `false`. | `N1` |
| **AUD-05** | **P0** | Concurrency / Idempotency | `WorkOrderController` runs `findValid()`, domain mutation, and `store()` in 3 separate transactions (TOCTOU duplicate creation under concurrent retries); `POST /api/v1/meters/{id}/readings` ignores `Idempotency-Key` entirely despite `OfflineSyncQueue` sending it. | `N1` |
| **AUD-06** | **P0** | Concurrency / PM | `PreventiveService.createOccurrenceIfAbsent()` creates the Work Order before inserting into `pm_occurrences` and catches `DataIntegrityViolationException` inside `@Transactional` (which aborts the PostgreSQL transaction). `onMeterReading` also skips intermediate buckets and can move `last_triggered_reading` backwards. | `N1` |
| **AUD-07** | **P0** | Hierarchy Safety | `AssetService.patchAsset()` only rejects `assetId.equals(newParent)`, allowing 2+ hop cycles (`A → B → A`) that cause infinite loops in `WITH RECURSIVE` (`getAssetTree`). | `N1` |
| **AUD-08** | **P0** | Job Isolation | `TenantJobRunner.runForEachTenant()` has no per-tenant `try/catch`; a failure in one tenant (e.g., quota exceeded) aborts scheduled jobs for all subsequent tenants. | `N1` |
| **AUD-09** | **P0** | Authorization & Quotas | `WorkOrderService.presignAttachment()` does not check technician assignment or terminal WO status (`CLOSED`/`CANCELLED`); `patchWorkOrder()` lacks optimistic locking and priority allowlist; `MeteringAndLifecycleController.computeUsage()` returns hardcoded `1000`/`500` instead of querying `tenant_quotas`; `max_storage_mb` is never enforced. | `N1` |
| **AUD-10** | **P0** | CI/CD Deploy & Terraform | `.github/workflows/deploy.yml` never waits for the Flyway ECS task exit code, does not register a new ECS task definition revision with `${{ github.sha }}`, and hardcodes `us-east-1`. `infra/terraform/modules/ecs/main.tf` omits OIDC/S3 env vars on API and omits `KC_DB`/`KC_HOSTNAME`/ALB wiring on Keycloak. `V003` hardcodes `PASSWORD 'g1_app_pass'`. | `N1` |
| **AUD-11** | **P0** | Local Full-Stack DX | `frontend/Dockerfile` lacks an `nginx.conf` reverse proxy for `/api/*` and SPA `try_files`, runs as `root`, and runs `npm install` instead of `npm ci`; `App.tsx` lacks `/api/v1/auth/me` session bootstrapping and login handling. | `N1` |
| **AUD-12** | **P1** | Outbox Relay | `OutboxService` has no `@Scheduled` worker, defaults to a `log.debug` no-op publisher, holds PG transactions/locks open during external `publish()` I/O, and lacks retry backoff (`next_attempt_at`) and Dead-Letter Queue (`DEAD_LETTER`) handling. | `N2` |
| **AUD-13** | **P1** | Simulated Adapters | S3 presigned URLs are hardcoded unsigned strings; QR labels render SHA-256 hash bits instead of scannable ISO/IEC 18004 QR matrices; `PilotNotificationAdapter` only logs; `TenantRoutingDataSource` is not wired as a Spring `@Bean`; `TenantRateLimitFilter` uses unbounded node-local memory. | `N2` |
| **AUD-14** | **P2** | Frontend & PWA Maturity | `App.tsx` refetches 9 endpoints on every mutation, has no URL routing (breaking QR deep links), no cursor pagination for Work Orders (`LIMIT 200`), never registers `sw.js`, stores offline queue in `localStorage`, has no linter/formatter, and Playwright E2E is neither installed nor wired in CI (with stale selectors). | `N3` |
| **AUD-15** | **P3** | Observability & Supply Chain | No distributed OTel tracing or structured JSON logs with MDC correlation; `slos.yaml` is not wired to CloudWatch alarms; `ReportingService` executes 6 sequential queries; Checkov runs with `soft_fail: true`; no OpenAPI drift check; PITest covers only 3 helper classes (49 mutants). | `N4` |

---

## 2. Target Architecture & Release Progression

```mermaid
flowchart LR
    N1["Phase N1 (v1.0.0 GA)<br/>Production Blockers, Security,<br/>Domain Bugs & Deploy Fixes"]
    N2["Phase N2 (v1.1.0)<br/>Real Cloud Adapters:<br/>Outbox SNS, S3 SigV4, ZXing QR,<br/>SES/WhatsApp, Silo Bean"]
    N3["Phase N3 (v1.2.0)<br/>Industrial Frontend & PWA:<br/>Router, TanStack Query, Auth UI,<br/>Workbox + IndexedDB, E2E CI"]
    N4["Phase N4 (v2.0.0)<br/>Observability, Supply Chain,<br/>TCO Costing, Camera QR &<br/>Keycloak User Admin"]

    N1 --> N2 --> N3 --> N4
```

| Phase | Target Tag | Primary Outcome |
|---|---|---|
| **`N1`** | `v1.0.0` (GA) | Zero known correctness/security/deploy bugs; `docker compose up --build` works end-to-end with real Keycloak login; AWS ECS deploy pipeline is safe and deterministic. |
| **`N2`** | `v1.1.0` | Zero simulated external adapters in production paths: real AWS SNS outbox worker with DLQ, real S3 SigV4 presigning + purge, real scannable QR codes, real SES/WhatsApp HTTP delivery, wired Pool/Silo routing, and distributed rate limiting. |
| **`N3`** | `v1.2.0` | Production-grade React + TypeScript CMMS client & offline-first field PWA with URL routing, TanStack Query, Workbox + IndexedDB, `es-MX`/`en` i18n, ESLint/Prettier, and automated Playwright E2E in CI. |
| **`N4`** | `v2.0.0` | Enterprise readiness: end-to-end OTel tracing + JSON structured logs, Terraform SLO alarms + CloudFront/WAFv2, OpenAPI contract drift gate, expanded PITest, maintenance TCO costing, mobile camera QR scanner, and tenant user administration. |

---

## 3. Planned Expand-Only Database Migrations (`V007` → `V010`)

All migrations strictly follow **ADR-014 (Expand-Contract)** and **ADR-007 (100% Forced RLS)**. Every new table containing `tenant_id` MUST execute `GRANT ... TO g1_app`, `ENABLE ROW LEVEL SECURITY`, `FORCE ROW LEVEL SECURITY`, and create `tenant_isolation_<table>` using `g1_current_tenant()`.

| Migration | Phase | Schema Changes |
|---|---|---|
| `V007__n1_idempotency_flags_and_rls_fixes.sql` | `N1` | 1. Add `tenant_feature_flags(tenant_id, flag_key, enabled, updated_by, updated_at)` with PK `(tenant_id, flag_key)` and forced RLS.<br/>2. Expand `idempotency_keys` with `state VARCHAR(16) NOT NULL DEFAULT 'COMPLETED'` (`IN_PROGRESS`, `COMPLETED`) so atomic claim-before-mutate works without race conditions.<br/>3. Add `CHECK (priority IN ('LOW','MEDIUM','HIGH','CRITICAL'))` (NOT VALID → VALIDATE) on `work_orders`. |
| `V008__n2_outbox_dlq_attachments_silo_registry.sql` | `N2` | 1. Expand `outbox_events`: add `next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now()`, `last_error TEXT`, `locked_until TIMESTAMPTZ`, and extend `status` check to include `'DEAD_LETTER'`; add partial index `(tenant_id, next_attempt_at) WHERE status = 'PENDING'`.<br/>2. Expand `work_order_attachments`: add `upload_status VARCHAR(16) NOT NULL DEFAULT 'PENDING'` (`PENDING`, `CONFIRMED`, `DELETED`) and `confirmed_at TIMESTAMPTZ`.<br/>3. Create `tenant_silo_datasources(tenant_id PRIMARY KEY, secret_arn, jdbc_url, active, updated_at)` (control-plane table, non-RLS, admin-only access).<br/>4. Create `rate_limit_buckets` (if using PostgreSQL-backed Bucket4j proxy manager). |
| `V009__n3_work_order_search_indexes.sql` | `N3` | 1. Add composite cursor pagination index `idx_work_orders_cursor ON work_orders(tenant_id, created_at DESC, id DESC)`.<br/>2. Enable `pg_trgm` (optional/conditional) or `to_tsvector` GIN index on `assets(name, code)` and `work_orders(title, number)` for fast plant search. |
| `V010__n4_maintenance_costing_and_labor.sql` | `N4` | 1. Add `unit_cost_cents BIGINT NOT NULL DEFAULT 0 CHECK (unit_cost_cents >= 0)` to `parts` and `unit_cost_cents BIGINT NOT NULL DEFAULT 0` snapshot to `stock_movements`.<br/>2. Create `work_order_labor_logs(id, tenant_id, work_order_id, technician, minutes_worked, hourly_rate_cents, notes, logged_at)` with forced RLS and `g1_app` grants. |

---

## 4. Detailed Phase Breakdown

---

### Phase `N1` · Production Blockers, Security Hardening & Domain Correctness (`v1.0.0` GA)

**Objective:** Eliminate every P0 defect found in the audit so the application is strictly correct under concurrency, genuinely works with Keycloak BFF + CSRF in real browsers, runs end-to-end with `docker compose up --build`, and deploys reliably to AWS ECS.

#### N1.1 · Keycloak BFF, Role Mapping & SPA CSRF Hardening
- **Files:**
  - `backend/src/main/java/com/g1/cmms/tenancy/SecurityConfig.java`
  - `backend/src/main/java/com/g1/cmms/tenancy/TenantPrincipalFilter.java`
  - `backend/src/main/resources/application.yml`
  - `infra/keycloak/g1-realm.json`
- **Implementation:**
  1. Implement `KeycloakAuthoritiesMapper` (`OAuth2UserService<OidcUserRequest, OidcUser>` + `JwtAuthenticationConverter`) extracting Keycloak `realm_access.roles` (and optional client roles under `resource_access.g1-bff.roles`) into `ROLE_<UPPERCASE>` `GrantedAuthority` instances, plus mapping Keycloak 26 Organization attributes (`organization.<alias>.tenant_id` or `tenant_id` claim) into `G1Principal`.
  2. Configure Spring Security's SPA CSRF pattern in `SecurityConfig`:
     - Use `CookieCsrfTokenRepository.withHttpOnlyFalse()` paired with a `SpaCsrfTokenRequestHandler` (uses `CsrfTokenRequestAttributeHandler` when the header `X-XSRF-TOKEN` is present and `XorCsrfTokenRequestAttributeHandler` for form submissions) plus a `CsrfCookieFilter` forcing deferred CSRF token resolution on `GET` requests.
  3. Add HTTP security response headers (`Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, HSTS when `SESSION_COOKIE_SECURE=true`).
  4. Move Actuator/Prometheus off the public API port or lock down `/actuator/prometheus`:
     - Configure `management.server.port=${MANAGEMENT_PORT:8081}` (or `0`/disabled in MockMvc tests) and restrict `/actuator/prometheus` to internal network / management port only, keeping `/actuator/health` for ALB target group checks (or add explicit ALB deny rule on `/actuator/prometheus`).
  5. Add env-driven OAuth2 client & resource-server configuration templates in `application.yml` (`spring.security.oauth2.client.provider.keycloak.issuer-uri`, `client-id`, `client-secret`, `spring.security.oauth2.resourceserver.jwt.issuer-uri`).
  6. Enhance `infra/keycloak/g1-realm.json` with deterministic local-dev seed users (one per role in `plant-alpha` and `plant-beta`, e.g., `admin@alpha.g1-cmms.local`, `tech@alpha.g1-cmms.local`) and a proper realm-role protocol mapper so `docker compose up` supports immediate interactive OIDC login.
- **Verification:**
  - Extend `SecurityBffAndAuthTest` with real Keycloak-shaped JWT (`realm_access: { roles: ["PLANNER"] }`) and `OidcUser` tests verifying `ROLE_PLANNER` is extracted without synthetic authorities.
  - Add real browser-style double-submit cookie CSRF test (`GET /api/v1/auth/me` → read `XSRF-TOKEN` cookie → send raw cookie in `X-XSRF-TOKEN` header → `201 Created`).

#### N1.2 · Domain Correctness, Concurrency & Multi-Tenancy Bug Fixes
- **Files:**
  - `backend/src/main/resources/db/migration/V007__n1_idempotency_flags_and_rls_fixes.sql`
  - `backend/src/main/java/com/g1/cmms/metering/TenantFeatureFlagService.java`
  - `backend/src/main/java/com/g1/cmms/tenancy/IdempotencyService.java`
  - `backend/src/main/java/com/g1/cmms/workorders/internal/WorkOrderController.java`
  - `backend/src/main/java/com/g1/cmms/workorders/internal/WorkOrderService.java`
  - `backend/src/main/java/com/g1/cmms/assets/internal/AssetController.java`
  - `backend/src/main/java/com/g1/cmms/assets/internal/AssetService.java`
  - `backend/src/main/java/com/g1/cmms/preventive/internal/PreventiveService.java`
  - `backend/src/main/java/com/g1/cmms/tenancy/TenantJobRunner.java`
  - `backend/src/main/java/com/g1/cmms/tenancy/QuotaEnforcementService.java`
  - `backend/src/main/java/com/g1/cmms/metering/MeteringAndLifecycleController.java`
- **Implementation:**
  1. **Tenant Feature Flags (`AUD-04`):** Back `TenantFeatureFlagService` with a PostgreSQL-backed OpenFeature `FeatureProvider` reading from `tenant_feature_flags` (with short-TTL Caffeine cache invalidated on write) so tenant overrides are strictly isolated, persistent, and consistent across ECS replicas.
  2. **Atomic `Idempotency-Key` (`AUD-05`):**
     - Refactor `IdempotencyService` to expose `executeIdempotent(UUID tenantId, String key, String requestHash, int successStatus, Supplier<T> action, Class<T> type)` executing inside a **single `@Transactional` boundary**:
       - `INSERT INTO idempotency_keys (..., state) VALUES (..., 'IN_PROGRESS') ON CONFLICT (tenant_id, key) DO NOTHING`.
       - If insert returns `0`, `SELECT ... FOR UPDATE` the existing row: validate `request_hash` (`422` on mismatch), return cached response if `COMPLETED` (or `409 Conflict` if still `IN_PROGRESS`).
       - Otherwise execute `action.get()`, serialize body, and `UPDATE idempotency_keys SET state = 'COMPLETED', response_status = ..., response_body = ...`.
     - Wire `Idempotency-Key` into `AssetController.recordReading` (`POST /api/v1/meters/{id}/readings`) as well as `WorkOrderController.create` and `transition`.
  3. **Preventive Maintenance Concurrency & Meter Buckets (`AUD-06`):**
     - In `PreventiveService.createOccurrenceIfAbsent()`: insert into `pm_occurrences` **first** using `INSERT ... ON CONFLICT (pm_plan_id, due_key) DO NOTHING RETURNING id` (making `work_order_id` nullable temporarily or pre-generating the WO UUID in the same transaction) so no `DataIntegrityViolationException` ever aborts the PG transaction.
     - In `onMeterReading()`: compute `startBucket = (long) Math.floor(lastTriggered / every) + 1` and `endBucket = (long) Math.floor(event.value() / every)`; iterate from `startBucket` to `endBucket` (capped safely, e.g., max 10 catch-up occurrences with warning log), and only update `last_triggered_reading = GREATEST(last_triggered_reading, endBucket * every)`.
  4. **Asset Hierarchy Cycle Protection (`AUD-07`):**
     - In `AssetService.patchAsset()`: verify `newParent` exists for `tenantId` (`404` otherwise), walk ancestors of `newParent` via a recursive CTE to ensure `assetId` is not an ancestor (`409 Conflict` on cycle), and add PostgreSQL `CYCLE id SET is_cycle USING path` guard to `getAssetTree()`.
  5. **Per-Tenant Job Fault Isolation (`AUD-08`):**
     - In `TenantJobRunner.runForEachTenant()`: wrap each tenant execution in `try/catch (RuntimeException ex)`, log structured error with `tenantId`, increment Micrometer counter `g1.jobs.tenant.failures`, and continue processing remaining tenants.
  6. **WorkOrder & Quota Consistency (`AUD-09`):**
     - In `WorkOrderService.presignAttachment()`: reject if `TECHNICIAN` is not assigned to the WO (`403`), reject if status is `CLOSED` or `CANCELLED` (`409`), and call `quotaEnforcementService.checkStorageQuota(tenantId, mbRoundedUp)`.
     - In `WorkOrderService.patchWorkOrder()`: enforce allowed priority enum (`LOW`, `MEDIUM`, `HIGH`, `CRITICAL`) and accept optional `If-Match` ETag / optimistic version check (`412 Precondition Failed` on mismatch).
     - In `MeteringAndLifecycleController.computeUsage()`: query actual `max_work_orders_month`, `max_storage_mb`, `max_ai_calls_month` from `tenant_quotas` (falling back to defaults only if no row exists).
- **Verification:**
  - Add 8-thread concurrent `Idempotency-Key` race test in `DistributedConcurrencyTest` (exact 1 work order / 1 meter reading created across 8 simultaneous identical requests).
  - Add multi-tenant feature flag isolation test (toggling Tenant A never affects Tenant B).
  - Add multi-hop cycle rejection test (`A → B → C → A` returns `409`).
  - Add `TenantJobRunner` fault-isolation test (Tenant A throws → Tenant B still succeeds).
  - Verify `RlsCoverageAndEnforcementTest` stays at `100%` with `tenant_feature_flags`.

#### N1.3 · End-to-End Local Docker Compose & Frontend Proxy / CSRF Fix
- **Files:**
  - `frontend/nginx.conf` (new)
  - `frontend/Dockerfile`
  - `docker-compose.yml`
  - `frontend/src/offline/offlineQueue.ts`
  - `frontend/src/App.tsx`
- **Implementation:**
  1. Create `frontend/nginx.conf` proxying `/api/`, `/oauth2/`, `/login/`, `/logout` to `http://backend:8080` with `X-Forwarded-*` headers, serving static assets with immutable caching for `/assets/*`, and falling back via `try_files $uri $uri/ /index.html` for SPA routes.
  2. Harden `frontend/Dockerfile`: copy `package.json` + `package-lock.json`, run `npm ci`, switch runtime image to `nginxinc/nginx-unprivileged:1.27-alpine` listening on port `8080` (non-root).
  3. Update `docker-compose.yml`: map frontend `5173:8080`, wire Keycloak OIDC env vars (`G1_OIDC_ENABLED=true`, issuer URI, client secret), enable `OTEL_METRICS_ENABLED=true`, and add backend healthcheck (`wget -qO- http://localhost:8080/actuator/health`).
  4. Fix `frontend/src/offline/offlineQueue.ts`: read `XSRF-TOKEN` via `readCsrfToken()` and send `X-XSRF-TOKEN` header on every `POST`; classify `401`/`403` cleanly (surface auth-required error instead of silently looping forever).
- **Verification:**
  - `docker compose up --build -d` followed by smoke test verifying `http://localhost:5173` loads, `/api/v1/auth/me` proxies cleanly to backend, and Keycloak login succeeds.
  - Add Vitest test in `offlineQueue.test.ts` asserting `X-XSRF-TOKEN` header is sent during `flush()`.

#### N1.4 · AWS ECS Deployment Pipeline & Terraform Production Fixes
- **Files:**
  - `.github/workflows/deploy.yml`
  - `infra/terraform/modules/ecs/main.tf`
  - `infra/terraform/modules/alb/main.tf`
  - `infra/terraform/modules/rds/main.tf`
  - `infra/terraform/environments/prod/main.tf`
  - `infra/terraform/environments/staging/main.tf`
  - `backend/src/main/resources/db/migration/V003__f2_users_audit_sessions_and_rls.sql` (do NOT edit applied migration checksum if already deployed; instead document RDS bootstrap script + `V007` or Secrets Manager rotation hook for `g1_app` password)
- **Implementation:**
  1. Fix `.github/workflows/deploy.yml`:
     - Parameterize `AWS_REGION: ${{ vars.AWS_REGION || 'us-east-1' }}` per ADR-012.
     - Register a new ECS task definition revision for both `flyway-migrate` and `api` substituting the exact `${{ github.sha }}` image digest/tag (`aws-actions/amazon-ecs-render-task-definition`).
     - Wait for Flyway task completion (`aws ecs wait tasks-stopped`) and fail the job immediately if container `exitCode != 0`.
     - Deploy the newly registered API task definition revision and wait for `services-stable`.
     - Upload `sbom-api.cdx.json` via `actions/upload-artifact@v4`.
  2. Fix `infra/terraform/modules/ecs/main.tf`:
     - Inject `keycloak_client_secret_arn`, `OIDC_ISSUER_URI`, `S3_ATTACHMENTS_BUCKET`, and `DB_APP_*` into the `api` and `flyway_migrate` task definitions as appropriate.
     - Wire Keycloak ECS task with `KC_DB=postgres`, RDS credentials from Secrets Manager, `KC_HOSTNAME`, `KC_PROXY_HEADERS=xforwarded`, and an ALB target group + host-based listener rule (`auth.<domain>`).
     - Add explicit ALB listener rule returning `403` for `/actuator/prometheus` (defense-in-depth alongside management port separation).
  3. Harden `infra/terraform/modules/rds/main.tf`:
     - Add `multi_az = var.multi_az` (default `true` in `prod`, `false` in `staging`), `performance_insights_enabled = true`, and option for `manage_master_user_password = true`.
  4. Align `backend/build.gradle.kts` version to `1.0.0`.
- **Exit Criteria (`v1.0.0` GA):**
  - `./gradlew spotlessCheck check pitest` 100% green (`>= 90%` JaCoCo, `0` Error Prone warnings).
  - `npm run check` 100% green (`>= 85%` Vitest coverage).
  - `terraform fmt -check -recursive infra/terraform` & `terraform validate` green for `prod` and `staging`.
  - Full `docker compose up --build` interactive walkthrough passes with zero 404/403 proxy or CSRF failures.

---

### Phase `N2` · Real Cloud & Field Integrations (`v1.1.0`)

**Objective:** Replace every simulated/stubbed adapter in `v1.0.0` with production-grade, fail-safe implementations while keeping clean ports so local tests remain fast and deterministic.

#### N2.1 · Production Outbox Worker, Exponential Backoff, DLQ & AWS SNS Publisher
- **Files:**
  - `backend/build.gradle.kts` (add `software.amazon.awssdk:bom`, `sns`, `s3`, `sesv2`)
  - `backend/src/main/resources/db/migration/V008__n2_outbox_dlq_attachments_silo_registry.sql`
  - `backend/src/main/java/com/g1/cmms/integration/OutboxService.java`
  - `backend/src/main/java/com/g1/cmms/integration/ScheduledOutboxRelay.java` (new)
  - `backend/src/main/java/com/g1/cmms/integration/SnsOutboxPublisher.java` (new)
- **Implementation:**
  1. **Decouple DB locks from network I/O:**
     - Step 1 (short TX): Claim up to `batchSize` rows where `status = 'PENDING' AND next_attempt_at <= now() AND (locked_until IS NULL OR locked_until < now())` using `FOR UPDATE SKIP LOCKED`, setting `locked_until = now() + interval '60 seconds'`. Commit immediately.
     - Step 2 (outside DB TX): Call `publisher.publish(envelope)` with strict connect/read timeouts.
     - Step 3 (short TX): On success, mark `status = 'PUBLISHED', published_at = now(), locked_until = NULL`; on failure, increment `attempts`, compute exponential backoff `next_attempt_at = now() + least(3600s, 2^attempts * 5s)`, record `last_error`, and transition to `'DEAD_LETTER'` when `attempts >= maxAttempts` (default `10`).
  2. Create `ScheduledOutboxRelay` running every 5 seconds (`@Scheduled(fixedDelayString = "${g1.outbox.poll-ms:5000}")`), iterating tenants via `TenantJobRunner`, with Micrometer gauges for `g1.outbox.pending` and `g1.outbox.dead_letter`.
  3. Implement `SnsOutboxPublisher` (`@ConditionalOnProperty("g1.outbox.sns.topic-arn")`) publishing CloudEvents JSON to AWS SNS with `MessageAttributes` (`eventType`, `tenantId`, `schemaVersion`) for SQS subscription filtering by G2, retaining a `LoggingOutboxPublisher` fallback for local dev/tests.
  4. Add admin DLQ replay endpoint `POST /api/v1/admin/outbox/dead-letter/replay` (`ADMIN` role) to re-queue DLQ events after downstream recovery.

#### N2.2 · Real AWS S3 SigV4 Presigned Attachments & Verifiable S3 Tenant Purge
- **Files:**
  - `backend/src/main/java/com/g1/cmms/workorders/internal/AttachmentStoragePort.java` (new)
  - `backend/src/main/java/com/g1/cmms/workorders/internal/S3AttachmentStorageAdapter.java` (new)
  - `backend/src/main/java/com/g1/cmms/workorders/internal/WorkOrderService.java`
  - `backend/src/main/java/com/g1/cmms/workorders/internal/WorkOrderController.java`
  - `backend/src/main/java/com/g1/cmms/metering/MeteringAndLifecycleController.java`
- **Implementation:**
  1. Introduce `AttachmentStoragePort` with `presignPut(...)`, `presignGet(...)`, `headObject(...)`, and `deletePrefix(String s3Prefix)`.
  2. Implement `S3AttachmentStorageAdapter` using AWS SDK v2 `S3Presigner` + `S3Client` (enforcing `ContentType`, `ContentLength`, 15-min TTL, and tenant prefix `tenants/{tenantId}/work-orders/{woId}/...`) plus a local/LocalStack-compatible stub adapter when `g1.storage.s3.bucket` is unset.
  3. Add `POST /api/v1/work-orders/{id}/attachments/{attachmentId}/confirm` verifying object existence and exact byte size via `HeadObject` before marking `upload_status = 'CONFIRMED'` and recording `STORAGE_MB` metering.
  4. Update `DELETE /api/v1/tenant/purge`: invoke `AttachmentStoragePort.deletePrefix("tenants/" + tenantId + "/")`, purge active `spring_session` rows for that tenant's users, record actual S3 object deletion count in `TenantPurgeReceipt`, and emit `TenantDeleted` CloudEvent.

#### N2.3 · Scannable ISO/IEC 18004 QR Labels & Real Notification Channels
- **Files:**
  - `backend/build.gradle.kts` (add `com.google.zxing:core`)
  - `backend/src/main/java/com/g1/cmms/pilot/PilotOperationsController.java`
  - `backend/src/main/java/com/g1/cmms/integration/PilotNotificationAdapter.java`
- **Implementation:**
  1. Replace `renderDeterministicQrSvg()` in `PilotOperationsController` with ZXing `QRCodeWriter.encode(targetUrl, BarcodeFormat.QR_CODE, ...)` rendered to crisp SVG `<path>`/`<rect>` elements with Error Correction Level `M` (survives industrial oil/scratches), configurable `g1.public-base-url`, and a unit test that **decodes the generated SVG bit matrix back with ZXing `QRCodeReader`** to prove scannability.
  2. Implement real HTTP/SDK dispatching in `PilotNotificationAdapter`:
     - AWS SES v2 `SesV2Client.sendEmail(...)` for `EMAIL_SES`.
     - Spring `RestClient` POST to `${g1.notifications.whatsapp-cloud-url}/${phoneNumberId}/messages` with Bearer token from Secrets Manager for `WHATSAPP_CLOUD_API`, tested with WireMock / `MockRestServiceServer`.

#### N2.4 · Production Wiring of `TenantRoutingDataSource` & Distributed Rate Limiting
- **Files:**
  - `backend/src/main/java/com/g1/cmms/tenancy/TenancyDataSourceConfig.java` (new)
  - `backend/src/main/java/com/g1/cmms/tenancy/TenantRateLimitFilter.java`
- **Implementation:**
  1. Wire `TenantRoutingDataSource` as the `@Primary DataSource` bean wrapping the pooled HikariCP `DataSource`, loading active `SILO` entries from `tenant_silo_datasources` at startup (with `LazyConnectionDataSourceProxy` so connection acquisition happens *after* `TenantContext` is bound) and ensuring graceful Hikari pool shutdown on unregister/context close.
  2. Upgrade `TenantRateLimitFilter`:
     - Replace raw `ConcurrentHashMap` with either PostgreSQL-backed Bucket4j (`bucket4j-postgresql`) for cross-replica enforcement or a bounded `Caffeine` cache (max 10,000 tenants, 15-min expireAfterAccess) paired with AWS WAFv2 rate-based rules at the ALB edge.
     - Emit `X-Rate-Limit-Limit`, `X-Rate-Limit-Remaining`, and `Retry-After` headers plus a Micrometer counter `g1.ratelimit.rejected`.

- **Exit Criteria (`v1.1.0`):**
  - Outbox crash + DLQ + backoff test passes (poison event moves to `DEAD_LETTER` without blocking subsequent events).
  - ZXing round-trip test decodes the exact target URL from `GET /api/v1/assets/{id}/qr`.
  - S3 adapter tested against LocalStack/Testcontainers or mocked AWS SDK v2 `S3Presigner`; `TenantRoutingDataSource` active in Spring Boot integration context.

---

### Phase `N3` · Industrial Frontend Architecture & True Offline Field PWA (`v1.2.0`)

**Objective:** Transform the React frontend from a prototype shell into a resilient, fast, accessible, bilingual industrial web application and field-ready offline PWA backed by automated E2E tests in CI.

#### N3.1 · Routing, Auth Context, TanStack Query & Cursor Pagination
- **Files:**
  - `frontend/package.json` (`react-router-dom`, `@tanstack/react-query`, `idb`, `vite-plugin-pwa`, `i18next`, `react-i18next`, `eslint`, `@playwright/test`)
  - `frontend/src/App.tsx`, `frontend/src/main.tsx`
  - `frontend/src/auth/AuthContext.tsx` (new)
  - `frontend/src/api/client.ts`
  - `backend/src/main/java/com/g1/cmms/workorders/internal/WorkOrderService.java` & `WorkOrderController.java`
- **Implementation:**
  1. **URL Routing & QR Deep Links:** Introduce `react-router-dom` with routes `/work-orders`, `/work-orders/:id`, `/assets`, `/assets/:id/report-failure` (QR scan landing page with pre-selected asset and 1-tap corrective WO submission), `/inventory`, `/pm`, `/field`, `/admin`, and `/login`.
  2. **BFF Auth & Role-Aware UI:** Add `AuthProvider` querying `GET /api/v1/auth/me`, displaying active user, tenant badge, and role in the top bar, redirecting unauthenticated sessions (`401`) to `/login` (with "Sign in with SSO / Keycloak" button pointing to `/oauth2/authorization/keycloak`), and hiding/disabling controls not permitted by RBAC (e.g., Admin tab for `VIEWER`/`TECHNICIAN`).
  3. **TanStack Query:** Replace `refreshAll()` in `App.tsx` with scoped queries (`['workOrders', filters]`, `['assets', cursor]`, `['parts']`, `['kpis']`, etc.), selective query invalidation on mutations, loading skeletons, React ErrorBoundary, and non-blocking toast notifications.
  4. **API v2 & Cursor Pagination:**
     - Migrate `client.ts` from deprecated `/api/v1/metering/usage` to `/api/v2/metering/usage`.
     - Add cursor pagination (`cursor`, `limit`, `search`) to `GET /api/v1/work-orders` (keeping backward-compatible opt-in or v2 response envelope so `oasdiff` reports zero breaking changes on `/api/v1/work-orders`) and wire "Load more" / cursor navigation into `AssetsTreeView` and `WorkOrdersView`.

#### N3.2 · True Offline-First Technician PWA (Workbox + IndexedDB)
- **Files:**
  - `frontend/vite.config.ts`
  - `frontend/src/main.tsx`
  - `frontend/src/offline/offlineQueue.ts`
  - `frontend/src/components/FieldOpsView.tsx`
- **Implementation:**
  1. Replace hand-written `public/sw.js` with `vite-plugin-pwa` (Workbox `generateSW`), precaching all Vite hashed JS/CSS/font assets, automatic cache cleanup on update, and `NetworkOnly` for `/api/*`. Register the SW explicitly in `main.tsx` with an update prompt banner.
  2. Migrate `OfflineSyncQueue` storage from synchronous `localStorage` to **IndexedDB** (`idb` library) with schema versioning, storing pending work-order closures, meter readings, and optional queued photo `Blob`s.
  3. Attach `window.addEventListener('online', ...)` auto-flush (with exponential retry backoff), CSRF token refresh prior to flush (`GET /api/v1/auth/me`), and an interactive conflict-resolution modal for `409`/`422` items.

#### N3.3 · Frontend Quality Gates, Playwright E2E in CI & i18n (`es-MX` / `en`)
- **Files:**
  - `frontend/eslint.config.js` (new)
  - `frontend/e2e/cmms-flows.spec.ts`
  - `frontend/src/i18n/` (`en.json`, `es-MX.json`)
  - `.github/workflows/ci.yml`
- **Implementation:**
  1. Add ESLint (flat config with `typescript-eslint`, `react-hooks`, `jsx-a11y`) and add `npm run lint` to `npm run check`.
  2. Install `@playwright/test`, update `frontend/e2e/cmms-flows.spec.ts` to match current UI components and cover 5 journeys: (1) QR deep-link failure report, (2) WO lifecycle + checklist + part consumption, (3) Asset tree + QR SVG modal, (4) Offline toggle → queue mutation → reconnect sync, (5) PM generation & KPI dashboard.
  3. Add a `playwright-e2e` job in `.github/workflows/ci.yml` that starts PostgreSQL 17 + backend (`SPRING_PROFILES_ACTIVE=bench`) + built frontend and runs `npx playwright test` on every PR.
  4. Add `i18next` with `es-MX` (default for Mexican industrial pilot plants) and `en` language switcher in the header.

- **Exit Criteria (`v1.2.0`):**
  - `npm run check` (lint + typecheck + Vitest `>= 85%` + Vite PWA build) passes with 0 warnings.
  - Playwright E2E suite runs green in GitHub Actions against real PG17 + Java 25 backend.
  - Offline Lighthouse PWA installability & offline shell reload verified.

---

### Phase `N4` · Full Observability, Supply-Chain Hardening & CMMS v2 Differentiators (`v2.0.0`)

**Objective:** Deliver Principal/Staff-level operational visibility, automated compliance/contract governance, and high-value CMMS features that differentiate G1 in live industrial plant pilots.

#### N4.1 · Distributed Tracing, Structured Logs & Live SLO Alerting
- **Files:**
  - `backend/build.gradle.kts` (`micrometer-tracing-bridge-otel`, `opentelemetry-exporter-otlp`)
  - `backend/src/main/resources/application.yml`
  - `backend/src/main/java/com/g1/cmms/tenancy/TenantPrincipalFilter.java`
  - `infra/terraform/modules/monitoring/` (new)
  - `infra/terraform/modules/ecs/main.tf`
- **Implementation:**
  1. Enable Spring Boot 4 structured JSON logging (`logging.structured.format.console=ecs`) and populate SLF4J `MDC` in `TenantPrincipalFilter` with `tenantId`, `actor`, and `role` (strictly cleared in `finally`), automatically correlated with OpenTelemetry `traceId`/`spanId`.
  2. Export OTLP traces + metrics to the OTel Collector (and AWS ADOT sidecar in ECS) with tail-based / 10% head sampling configurable via env var.
  3. Create Terraform module `infra/terraform/modules/monitoring` materializing the SLOs from `docs/slo/slos.yaml` into real AWS CloudWatch Metric Alarms (ALB 5xx burn rate, p95 latency, RDS CPU/connections/free storage, ECS task restarts, Outbox DLQ count) routing notifications to an AWS SNS Ops topic.

#### N4.2 · Reporting SQL Optimization & RFC 4180 CSV Engine
- **Files:**
  - `backend/src/main/java/com/g1/cmms/reporting/internal/ReportingService.java`
  - `backend/src/main/java/com/g1/cmms/pilot/PilotOperationsController.java`
- **Implementation:**
  1. Consolidate the 5 separate `work_orders` queries in `ReportingService.computeKpis()` into a single aggregate query using PostgreSQL `FILTER (WHERE ...)` clauses + 1 grouped failure-mode query (cutting DB round trips from 6 to 2), add optional `siteId` and `assetId` filters, and compute asset-aware MTBF (`total_operating_hours / corrective_failures`).
  2. Replace naive `line.split(",")` in `PilotOperationsController` with Apache Commons CSV (RFC 4180 compliant: handles quoted commas, UTF-8 BOM, CRLF), enforce max payload size (`5 MB`) and max rows (`5,000`) to prevent DoS, and expose `GET /api/v1/imports/templates/{assets|parts}` returning downloadable CSV templates.

#### N4.3 · Supply-Chain Security, OpenAPI Drift Gate, PITest Expansion & Edge Hosting
- **Files:**
  - `.github/workflows/ci.yml`
  - `backend/build.gradle.kts`
  - `backend/src/test/java/com/g1/cmms/OpenApiContractDriftTest.java` (new)
  - `infra/terraform/modules/frontend_cdn/` (new — S3 + CloudFront OAC + Security Headers)
  - `infra/terraform/modules/waf/` (new — AWS WAFv2 Managed Rules + Rate Limiting)
- **Implementation:**
  1. **CI Security Gates:** Remove `soft_fail: true` from Checkov in `ci.yml` (document explicit inline skips with justification where intentional, e.g., ADR-013); add `gitleaks/gitleaks-action` and `aquasecurity/trivy-action` (FS + IaC config scan) on every PR; add Cosign keyless image signing in `deploy.yml`.
  2. **OpenAPI Drift Prevention:** Add `OpenApiContractDriftTest` introspecting Spring `RequestMappingHandlerMapping` and asserting every `/api/**` endpoint and HTTP method is documented in `openapi/openapi.yaml` (and vice versa), failing CI on undocumented endpoints.
  3. **Expanded PITest Mutation Suite:** Extend `pitest.targetClasses` in `backend/build.gradle.kts` to cover `TenantPrincipalFilter`, `QuotaEnforcementService`, `WorkOrderStateMachine`, `StockBalance`, `RruleScheduler`, and core service decision helpers with a `>= 85%` mutation threshold.
  4. **Terraform Edge & Frontend Hosting:** Add `frontend_cdn` module (private S3 bucket + CloudFront with OAC + CSP/HSTS response headers policy + SPA routing + `/api/*` ALB origin) and `waf` module (AWS Managed Common + SQLi + per-IP rate rule) attached to the ALB.

#### N4.4 · High-Impact CMMS v2 Product Capabilities
- **Files:**
  - `backend/src/main/resources/db/migration/V010__n4_maintenance_costing_and_labor.sql`
  - `backend/src/main/java/com/g1/cmms/workorders/` & `reporting/`
  - `backend/src/main/java/com/g1/cmms/tenancy/TenantUserAdminController.java` (new)
  - `frontend/src/components/QrScannerModal.tsx` (new)
- **Implementation:**
  1. **Maintenance Costing & Asset TCO:** Record technician labor (`POST /api/v1/work-orders/{id}/labor`) and spare-part unit cost snapshots on `ISSUE` movements, surfacing Total Cost of Maintenance by asset, site, and month in `GET /api/v1/reports/kpis` and `PlatformAdminView`.
  2. **Mobile Camera QR Scanner:** Add an in-app camera scanner (`BarcodeDetector` with lightweight fallback) in `FieldOpsView` / top bar allowing plant operators to scan physical QR labels and jump straight to `/assets/:id/report-failure` in under 15 seconds.
  3. **Tenant User & Role Administration:** Add `GET/POST/PATCH /api/v1/admin/users` (`ADMIN` role) backed by a `KeycloakAdminPort` to invite plant technicians/planners into the tenant's Keycloak Organization and manage roles without exposing the raw Keycloak Admin Console to customers.

- **Exit Criteria (`v2.0.0`):**
  - All PR security gates (`Checkov` hard-fail, `Trivy`, `gitleaks`, `oasdiff`, `OpenApiContractDriftTest`, `Playwright E2E`) pass green.
  - Re-run authenticated 70/30 k6 shift-change benchmark (`perf/k6/business-shift-change.js`) under PG17 RLS and publish updated before/after KPI latency numbers in `perf/k6/RESULTS.md`.
  - Refresh Spring Modulith PlantUML/AsciiDoc diagrams and `README.md` verified metrics table.

---

## 5. Verification Matrix & Quality Gates

Every phase must pass the following automated gates before tagging:

| Gate | Command | Required Threshold |
|---|---|---|
| Backend format + static analysis | `cd backend && ./gradlew spotlessCheck compileJava` | `0` Error Prone / NullAway warnings |
| Backend tests + PG17 RLS + Modulith + JaCoCo | `cd backend && ./gradlew check` | 100% tests pass, `>= 85%` per package (`>= 90%` global), `100%` RLS coverage, `0` cross-tenant leaks |
| Mutation testing | `cd backend && ./gradlew pitest` | `>= 85%` mutation score across expanded target classes |
| Frontend lint + types + unit + PWA build | `cd frontend && npm ci && npm run check` | `0` lint/TS errors, `>= 85%` Vitest line coverage |
| E2E browser journeys | `cd frontend && npx playwright test` | `5/5` core CMMS user journeys green |
| OpenAPI compatibility & drift | `oasdiff breaking` + `OpenApiContractDriftTest` | `0` breaking changes, `0` undocumented endpoints |
| Infrastructure & Security | `terraform fmt -check`, `terraform validate`, `checkov`, `trivy`, `gitleaks` | `0` HIGH/CRITICAL findings, hard-fail enabled |

---

## 6. Risk Register & Rollback Strategy

| Risk | Impact | Mitigation & Rollback |
|---|---|---|
| **Keycloak role mapper changes affect existing OIDC tokens** | Users receive `403` after upgrade | Support both `realm_access.roles` and direct Spring authorities in `KeycloakAuthoritiesMapper`; validate against live Keycloak 26 container in Testcontainers/Compose before release. |
| **PostgreSQL `V007`–`V010` migrations lock hot tables in prod** | Brief write stalls during deploy | Enforce expand-only DDL (`ADD COLUMN ... DEFAULT ...`, `CHECK (...) NOT VALID` followed by `VALIDATE CONSTRAINT`, `CREATE INDEX CONCURRENTLY` where needed); ECS Flyway task exits before API rollout and never drops columns in the same release. |
| **`TenantRoutingDataSource` pool exhaustion with many Silo tenants** | RDS connection limit reached | Cap per-silo Hikari `maximum-pool-size` conservatively (e.g., `5`), enforce RDS Proxy for scale, and keep `POOL` as default fallback for non-silo tenants. |
| **Service Worker caches stale SPA bundle** | Technicians run outdated UI | Configure Workbox `registerType: 'prompt'` with explicit version banner + `cleanupOutdatedCaches: true`, and never cache `/api/*` responses in SW. |
| **ECS rolling deploy failure** | Service degradation | ECS Deployment Circuit Breaker (`enable = true`, `rollback = true`) automatically reverts to previous task definition revision while expand-only schema stays backward-compatible. |
