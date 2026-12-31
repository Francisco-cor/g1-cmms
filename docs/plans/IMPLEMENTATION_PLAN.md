# G1 CMMS — Expanded Implementation Plan (F0 → F6)

> Engineering blueprint expanding [G1_plataforma_mantenimiento.md](./G1_plataforma_mantenimiento.md) into concrete architecture, pinned versions, schema migrations, module boundaries, API contracts, verification gates, and commit/release milestones.

---

## 1. Product Vision & System Boundaries

**G1 CMMS** is a multi-tenant Computerized Maintenance Management System built as the system of record for industrial plants:

- **Asset hierarchy & telemetry:** `Site → Area → Line → Equipment → Component`, asset models (mapped to manuals in companion service G2), criticality (`A | B | C`), meters & readings.
- **Work Order lifecycle:** Explicit finite-state machine with command-based transitions (`POST /api/v1/work-orders/{id}/transitions`), append-only audit trail (`work_order_events`), checklists (`work_order_tasks`), and ISO 14224 failure taxonomy (`failure_mode`, `cause`, `mechanism`, `remedy`).
- **Preventive Maintenance (PM):** Calendar (RRULE-based) and meter-threshold plans with idempotent occurrence generation (`UNIQUE(pm_plan_id, due_key)`) and distributed lock coordination (`ShedLock`).
- **Spare-Parts Inventory:** Immutable movement ledger (`stock_movements`) paired with atomic conditional stock level updates (`UPDATE stock_levels SET qty = qty - :n WHERE qty >= :n`) to guarantee non-negative stock under high concurrency.
- **KPIs & Reliability Reporting:** MTTR, MTBF (overall and by failure mode), PM compliance rate, and backlog breakdown.
- **G2 AI Companion Contract:** G1 publishes versioned CloudEvents via a transactional outbox (SNS → SQS). G2 never writes to G1 tables; it submits human-reviewed suggestions via `POST /api/v1/work-orders/{id}/suggestions`.

**Golden Rule (Evidence-Driven Metrics):** No benchmark, SLO, RPO/RTO, or AWS cost number is ever claimed unless measured and reproducible from artifacts in this repository. Local benchmark runs are explicitly labeled as local vs. AWS production runs.

---

## 2. Pinned Technology Stack (2026 Baseline)

| Layer | Technology | Pinned Version | Notes |
|---|---|---|---|
| Runtime | Eclipse Temurin OpenJDK (LTS) | `25.0.5.1` | Virtual threads ready, modern language features |
| Backend Framework | Spring Boot / Spring Framework | `4.2.1` / `7.x` | Jakarta EE 11, Jackson 3 (`tools.jackson`), JSpecify null-safety, native API versioning |
| Modularity | Spring Modulith | `2.2.0` | Enforced module boundaries (`ApplicationModules.verify()`) + transactional event publication outbox |
| Build & Quality | Gradle / Spotless / Error Prone / NullAway / JaCoCo | `9.9.4` / `8.12.0` / `2.54.0` / `0.14.4` | Compile-time `@NullMarked` enforcement |
| Database | PostgreSQL + Flyway | `17.12` | Real PostgreSQL 17 everywhere (Testcontainers in Docker/CI + local PG17), **never H2** |
| Property & Concurrency Testing | JUnit 5 + jqwik | `1.10.2` | State machine & inventory ledger invariants |
| Identity & Auth | Keycloak Organizations + Spring Security BFF + Spring Session JDBC | `26.x` | `HttpOnly; Secure; SameSite=Lax` cookies, CSRF token, zero tokens in browser JS |
| Reliability | Bucket4j + ShedLock + OpenTelemetry / Micrometer | `8.24.0` / `7.13.0` | Per-tenant token bucket, distributed job lock, OTLP export |
| Feature Flags | OpenFeature Java SDK | `1.23.0` | Tenant-targeted flag evaluation |
| Frontend | React 19 + TypeScript 5 + Vite 6 + Vitest + Playwright | Latest LTS | OpenAPI-generated typed client + Offline-first PWA (IndexedDB queue) |
| Infrastructure | Terraform (AWS) | `1.17.3` | S3 native state locking (no DynamoDB lock table), ECS Fargate Graviton, RDS PG17, ALB, S3, Secrets Manager, Budgets |
| Load Testing | Grafana k6 | `2.4.0` | 100-tenant shift-change load profile + nightly smoke |

---

## 3. Repository Layout

```text
.
├── G1_plataforma_mantenimiento.md   # Original product & phase strategy specification
├── IMPLEMENTATION_PLAN.md           # This expanded engineering blueprint
├── README.md                        # Overview, architecture, quickstart, verified metrics
├── LICENSE                          # MIT
├── SECURITY.md / CONTRIBUTING.md
├── docker-compose.yml               # Local full stack (Postgres 17, Keycloak 26, API, Web, OTel)
├── backend/                         # Java 25 + Spring Boot 4 + Spring Modulith Gradle project
│   ├── build.gradle.kts
│   ├── Dockerfile                   # Multi-stage ARM64-ready production container
│   └── src/
│       ├── main/java/com/g1/cmms/
│       │   ├── tenancy/             # TenantContext, RLS interceptor, DataSource router (Pool/Silo), BFF auth, AuditLog
│       │   ├── assets/              # Sites, AssetModels, Assets hierarchy (ETag), Meters & Readings, QR, CSV Import
│       │   ├── workorders/          # WorkOrders, explicit State Machine, Events, Tasks, ISO 14224 taxonomy, Idempotency
│       │   ├── preventive/          # PM Plans (CALENDAR/METER), RRULE preview, idempotent ShedLock generator
│       │   ├── inventory/           # Parts, StockLocations, StockLevels, immutable StockMovements ledger
│       │   ├── reporting/           # MTTR, MTBF, PM compliance, backlog KPIs
│       │   ├── integration/         # Transactional Outbox (CloudEvents), G2 Suggestions API, Notifications (SES/WhatsApp)
│       │   ├── metering/            # Per-tenant usage metering, quotas, unit cost, OpenFeature flags, tenant export/purge
│       │   └── web/                 # Problem Details handler, Rate Limit filter (Bucket4j), API Versioning, Demo seeder
│       ├── main/resources/db/migration/   # Expand/contract Flyway SQL migrations (V001..V012)
│       └── test/                    # Unit, jqwik property, Modulith verify, PG17 integration, concurrency, RLS leak, Pool/Silo
├── frontend/                        # React + TypeScript + Vite SPA + Offline PWA + Playwright E2E
│   ├── Dockerfile
│   ├── src/
│   │   ├── api/                     # OpenAPI-generated types & typed BFF fetch client
│   │   ├── offline/                 # IndexedDB queue + Idempotency-Key sync worker (F5)
│   │   └── pages/                   # Assets Tree, Work Orders, Inventory, PM Plans, KPIs, G2 Suggestions, Admin/Metering
│   └── e2e/                         # Playwright 3 critical user journeys
├── openapi/
│   └── openapi.yaml                 # Versioned OpenAPI 3.1 contract (checked by oasdiff)
├── contracts/
│   └── events/                      # Versioned CloudEvents JSON Schemas (G1 -> G2)
├── infra/
│   ├── keycloak/                    # Keycloak 26 Organizations realm export
│   ├── observability/               # Grafana SLO/burn-rate dashboards + OTel collector config
│   └── terraform/                   # AWS modular IaC (modules/ + environments/{prod,staging})
├── perf/k6/                         # Load & smoke test scripts + before/after benchmark reports
├── scripts/                         # Local PG17 helper, DR backup/restore drill, OpenAPI codegen
├── docs/
│   ├── adr/                         # ADR-001 through ADR-015
│   ├── slo/                         # SLO & burn-rate alert specs
│   ├── runbooks/                    # Operational incident & game day runbooks
│   ├── postmortems/                 # Game day blameless postmortem
│   ├── pilot/                       # 1-page agreement, LFPDPPP privacy notice, case study template
│   ├── security/                    # STRIDE threat model + OWASP ASVS L2 control matrix
│   └── articles/                    # Deep-dive technical article (RLS + Spring Boot 4)
└── .github/workflows/               # PR checks, security/IaC gates, deploy pipeline, nightly k6 & ZAP
```

---

## 4. Spring Modulith Module Boundaries

```text
                   ┌──────────────────────────────┐
                   │           tenancy            │  (Shared Kernel: TenantContext, Auth, RLS, Audit)
                   └──────────────┬───────────────┘
          ┌───────────────────────┼───────────────────────┬──────────────────────┐
          ▼                       ▼                       ▼                      ▼
   ┌─────────────┐        ┌──────────────┐        ┌─────────────┐       ┌──────────────┐
   │   assets    │◄───────│  workorders  │───────►│  inventory  │       │   metering   │
   └──────┬──────┘        └──────┬───────┘        └──────┬──────┘       └──────────────┘
          ▲                      │ (domain events)       │
          │               ┌──────┴───────┐               │
   ┌──────┴──────┐        ▼              ▼               ▼
   │  preventive │  ┌───────────┐  ┌──────────────────────────┐
   └─────────────┘  │ reporting │  │       integration        │ (Outbox -> CloudEvents, G2 Suggestions, SES/WhatsApp)
                    └───────────┘  └──────────────────────────┘
```

- Cross-module communication uses explicit public facades or Spring Modulith domain events (`ApplicationEventPublisher`), never reaching into `*.internal.*` packages.
- Enforced on every build via `ModularArchitectureTest` (`ApplicationModules.of(G1CmmsApplication.class).verify()`).

---

## 5. Flyway Migration Plan (Expand/Contract Discipline)

All schema changes follow expand/contract rules (ADR-014): new columns are nullable or defaulted, no destructive drops in the same release as code changes.

| Migration | Phase | Contents |
|---|---|---|
| `V001__initial_university_crud.sql` | F0 | Minimal `assets` and `work_orders` tables for the `v0.0-university` baseline |
| `V002__f1_core_domain.sql` | F1 | `tenants`, `sites`, `asset_models`, expanded `assets` (hierarchy, criticality, `version`), `meters`, `meter_readings`, ISO 14224 taxonomy tables, expanded `work_orders`, `work_order_events`, `work_order_tasks`, `pm_plans`, `pm_occurrences`, `parts`, `stock_locations`, `stock_levels`, `stock_movements`, `counters` |
| `V003__f2_users_audit_sessions_and_rls.sql` | F2 | `users` (Keycloak projection), `audit_log` (append-only), `spring_session*`, grants to non-owner role `g1_app`, `ENABLE` + `FORCE ROW LEVEL SECURITY` + `USING`/`WITH CHECK` policies on 100% of tenant-scoped tables |
| `V004__f4_outbox_idempotency_shedlock_indexes.sql` | F4 | Spring Modulith `event_publication` table, `idempotency_keys`, `shedlock`, composite indexes `(tenant_id, status, due_at)` & `(tenant_id, asset_id, created_at)` discovered via k6 load profiling |
| `V005__f6_suggestions_metering_tenancy_tiers.sql` | F6 | `suggestions` (G2 contract), `tenant_quotas`, `tenant_usage_events`, `tenant_data_sources` (Pool/Bridge/Silo routing), `tenant_deletion_receipts` |

---

## 6. Phase-by-Phase Execution Plan & Exit Gates

### F0 · University CRUD Baseline (`v0.0-university`)
- Minimal Spring Boot 4 + Java 25 CRUD for `Asset` and `WorkOrder`, Flyway `V001`, PostgreSQL 17, `docker-compose.yml`, React + TS table + form. No auth, no tenancy.
- **Exit gate:** Backend tests & build pass against real PG17; frontend builds & passes tests; tagged `v0.0-university`.

### F1 · Solid Domain Core (`v0.1.0-f1`)
- ADRs 001–005. Full modular monolith with Spring Modulith, `@NullMarked` + NullAway + Spotless + JaCoCo, ISO 14224 taxonomy, explicit WorkOrder state machine, atomic inventory ledger, calendar & meter PM plans, ETag/`If-Match` 412 optimistic locking, RFC 9457 Problem Details, OpenAPI 3.1 contract + generated TS client.
- **Exit gates:**
  - 100% of invalid transitions rejected with `409 Conflict` + Problem Details (parameterized test).
  - Inventory concurrency test (2 threads reserving last unit) passes 1,000 consecutive runs.
  - PM generation idempotency: running twice produces 0 duplicates.
  - JaCoCo line coverage ≥ 80% on `workorders`, `inventory`, `preventive`.
  - `ApplicationModules.verify()` passes and generates module documentation.

### F2 · Multi-Tenancy, Identity & Authorization (`v0.2.0-f2`)
- ADRs 006–010. Dual-barrier tenant isolation (`TenantContext` + `@TenantId` + PostgreSQL `FORCE ROW LEVEL SECURITY` under non-owner `g1_app` role via transaction-local `set_config('app.tenant_id', ?, true)`).
- Keycloak 26 Organizations realm config + Spring Security BFF (`oauth2Login`, Spring Session JDBC, `HttpOnly; Secure; SameSite=Lax`, CSRF) + RBAC (`ADMIN`, `PLANNER`, `TECHNICIAN`, `REQUESTER`, `VIEWER`) with domain rules & CSV permission matrix.
- **Exit gates:**
  - Cross-tenant leak suite: 0 leaks across all endpoints (cross-tenant read/write returns `404` and mutates 0 rows).
  - RLS schema coverage test: 100% of tables with `tenant_id` enforce `FORCE ROW LEVEL SECURITY` and return 0 rows without `app.tenant_id`.
  - Permission matrix CSV: 100% of role × endpoint combinations verified.
  - Background PM job isolation verified across tenants.

### F3 · Production v0.1 (`v0.3.0-f3`)
- ADRs 011–015. Modular Terraform (`network`, `ecr`, `rds`, `ecs` Graviton + circuit breaker + Flyway one-shot task, `alb`, `dns`, `s3`, `secrets`, `budgets` USD 80 alert, `iam` GitHub OIDC) with S3 native state locking.
- Production ARM64 Dockerfiles, OpenTelemetry OTLP instrumentation, GitHub Actions PR & deploy pipelines (`oasdiff`, CodeQL, Trivy, Syft SBOM, Checkov, `tflint`, `terraform plan`), and deterministic demo plant seeder (3 lines, 40 assets, 6 months of work orders).
- **Exit gates:** `terraform fmt -check` and `terraform validate` pass across all modules/environments; demo seeder verified idempotent; Dockerfiles & CI/CD pipelines validated.

### F4 · Measured Reliability (`v0.4.0-f4`)
- SLO spec (99.5% availability, p95 GET < 300ms / POST < 500ms, 99% PM freshness) + multi-window burn-rate alerts + Grafana dashboard JSON.
- Transactional Outbox (Spring Modulith Event Publication Registry → CloudEvents → SNS/SQS adapter), `Idempotency-Key` filter/store, Bucket4j per-tenant rate limiter (`429` + `Retry-After`), ShedLock on scheduled jobs.
- k6 load & smoke scripts executed locally against running Spring Boot 4 + PG17 to measure real before/after throughput & p95 latency.
- 3 operational runbooks + 1 simulated Game Day blameless postmortem.
- **Exit gates:** Crash-recovery outbox test (0 lost events), idempotency & rate-limit integration tests green, real k6 benchmark report committed, 3 runbooks + 1 postmortem published.

### F5 · Pilot Readiness & Field Operations (`v0.5.0-f5`)
- Bulk CSV import (assets & parts) with per-row error reporting; QR label endpoint (`GET /api/v1/assets/{id}/qr`) + quick failure reporting screen.
- Offline-first Technician PWA: service worker, manifest, IndexedDB local queue for work-order closure & meter readings synced with `Idempotency-Key`.
- Notification ports & adapters (AWS SES + official WhatsApp Cloud API).
- Full tenant data export (`GET /api/v1/tenant/export`), executable PG17 backup/restore DR drill script with measured local RTO, and 1-page pilot legal/LFPDPPP kit.
- **Exit gates:** CSV import, QR, export, and offline queue sync tests green; local PG17 backup/restore drill executed and RTO recorded.

### F6 · Senior+ SaaS Platform & G2 Integration (`v0.6.0-f6`)
- STRIDE Threat Model (G1+G2) + OWASP ASVS Level 2 matrix + nightly ZAP DAST workflow.
- Pool / Bridge / Silo tenancy routing (`AbstractRoutingDataSource` + tenant DB registry) verified with the **same cross-tenant leak test suite** in both `POOL` and `SILO` modes against two real PostgreSQL 17 databases (`g1_test` and `g1_silo_test`).
- Per-tenant metering, quotas, unit-cost API/dashboard, Spring Framework 7 API versioning with RFC 8594 `Deprecation`/`Sunset` headers, OpenFeature tenant feature flags, G2 `suggestions` contract + CloudEvents JSON Schema tests, verifiable tenant purge with cryptographic receipt, Playwright E2E suite, and a 1,500–2,000 word technical article.
- **Exit gates:** Leak suite green in Pool and Silo modes; contract tests green; STRIDE + ASVS + technical article published; all backend & frontend checks green.

---

## 7. Local Development & Testing Without Docker

This workspace supports **two modes for real PostgreSQL 17** (never H2):
1. **Testcontainers (automatic when Docker is available, including GitHub Actions CI).**
2. **External real PostgreSQL 17 (`G1_TEST_DB_URL` / `G1_SILO_TEST_DB_URL`)** — runs the exact same Flyway migrations, `g1_app` non-owner RLS policies, and concurrency tests against a local PostgreSQL 17 instance (e.g. `/Volumes/SSD_APFS/sdk/opt/pg17`).
