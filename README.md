# G1 CMMS — Multi-Tenant Maintenance Management Platform

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)
[![Java](https://img.shields.io/badge/Java-25%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791.svg)](https://www.postgresql.org/)

> Multi-tenant Computerized Maintenance Management System (CMMS) engineered across progressive phases (`F0` → `F6` + `E1` → `E5`) — from a university CRUD baseline (`v0.0-university`) to a `v1.0.0-rc1` Spring Modulith modular monolith with forced PostgreSQL 17 Row-Level Security, Keycloak Organizations BFF, AWS Terraform IaC, transactional outbox, offline technician PWA, Pool/Silo tenancy tiers, full industrial React UI, and 93%+ verified test coverage.

- **Documentation Index:** [docs/README.md](./docs/README.md)
- **Next-Level Plan (`N1` → `N4`, `v1.0.0` GA → `v2.0.0`):** [NEXT_LEVEL_IMPLEMENTATION_PLAN.md](./docs/plans/NEXT_LEVEL_IMPLEMENTATION_PLAN.md)
- **Historical Roadmaps & Plans:** [G1_plataforma_mantenimiento.md](./docs/plans/G1_plataforma_mantenimiento.md) · [IMPLEMENTATION_PLAN.md](./docs/plans/IMPLEMENTATION_PLAN.md) · [EXPANSION_PLAN_V2.md](./docs/plans/EXPANSION_PLAN_V2.md)
- **Architecture Decision Records:** [ADR-001 through ADR-015](./docs/adr/)
- **Technical Deep-Dive Article:** [Multi-Tenancy con RLS en Spring Boot 4: Lo que realmente se rompe](./docs/articles/multi-tenancy-rls-spring-boot-4.md)

## Architecture Highlights

- **Modular Monolith (Spring Modulith 2.2 + Spring Boot 4.2 + Java 25 LTS):** Enforced boundaries across `tenancy`, `assets`, `workorders`, `preventive`, `inventory`, `reporting`, `integration`, `demo`, `pilot`, and `metering` verified by `ApplicationModules.verify()`, with compile-time JSpecify `@NullMarked` + Error Prone + NullAway (**0 warnings**).
- **Domain Core:** Multi-site & asset-model catalog, hierarchical asset tree (`WITH RECURSIVE`) with ETag/`If-Match` (412), explicit finite-state Work Order transitions (`POST /transitions`) with append-only events, interactive checklists (`work_order_tasks`), tenant-prefixed S3 presigned attachments, ISO 14224 failure taxonomy, calendar (RRULE) & meter preventive scheduling with idempotent occurrences, and an immutable spare-parts movement ledger with atomic non-negative stock guards.
- **Dual-Barrier Multi-Tenancy (Pool & Silo):** Application tenant scoping + PostgreSQL 17 `FORCE ROW LEVEL SECURITY` under non-owner `g1_app` (`NOBYPASSRLS`) with transaction-local `set_config('app.tenant_id', ?, true)`, plus `TenantRoutingDataSource` for enterprise dedicated Silo databases.
- **Identity & Auth:** Keycloak 26 Organizations (`infra/keycloak/g1-realm.json`) behind a Spring Security BFF (`HttpOnly; Secure; SameSite=Lax` cookies in Spring Session JDBC, CSRF protection, zero tokens in browser JS) with 5-role RBAC (65-case matrix) + domain ownership rules.
- **Reliability & Field Ops:** Transactional outbox (`FOR UPDATE SKIP LOCKED`, CloudEvents 1.0 validated against Draft 2020-12 JSON Schemas), `Idempotency-Key` replay/conflict store, Bucket4j per-tenant rate limiter (`429`), monthly tenant quota enforcement (`429`), ShedLock distributed scheduling, Micrometer OTLP, CSV bulk onboarding, printable SVG QR asset labels, Offline Technician PWA queue, and verifiable SHA-256 tenant purge.
- **Industrial React + TypeScript Frontend:** 6 modular workspaces (Work Orders + Detail Drawer with Tasks, Timeline, S3 Attachments & G2 AI Suggestions; Sites/Models/Assets + QR SVG viewer; Spare Parts + Movement Ledger; PM Plans; Offline PWA + CSV Onboarding; Reliability KPIs, Metering/Quotas, Feature Flags & Audit Log).
- **Cloud IaC & Security:** 10 validated AWS Terraform modules (`infra/terraform/`, S3 native state lock, ECS Fargate Graviton with automatic circuit-breaker rollback, RDS PG17 KMS, AWS Budgets USD 80 alert), keyless GitHub OIDC deploy, STRIDE threat model, and OWASP ASVS Level 2 matrix.

## Phase & Release Progression (Git Tags)

| Phase | Git Tag | Milestone |
|---|---|---|
| `F0` | `v0.0-university` | Simple Asset & WorkOrder CRUD, Flyway, PostgreSQL 17, React table & form |
| `F1` | `v0.1.0-f1` | Spring Modulith domain core, state machine, inventory ledger, OpenAPI 3.1, jqwik & 1,000x concurrency test |
| `F2` | `v0.2.0-f2` | Forced PostgreSQL 17 RLS (`g1_app`), Keycloak 26 BFF, RBAC matrix, cross-tenant leak suite |
| `F3` | `v0.3.0-f3` | Validated AWS Terraform IaC (prod/staging), keyless OIDC CI/CD, OTLP, 40-asset Demo Plant seeder |
| `F4` | `v0.4.0-f4` | SLO burn-rate alerts, transactional outbox, Idempotency-Key, Bucket4j, ShedLock, k6, 3 runbooks & simulated postmortem |
| `F5` | `v0.5.0-f5` | Bulk CSV onboarding, SVG QR labels, Offline Technician PWA, SES/WhatsApp Cloud API ports, export, DR drill & LFPDPPP kit |
| `F6` | `v0.6.0-f6` | Pool/Silo routing across 2 PG17 DBs, G2 suggestions contract, OpenFeature flags, metering & API v2 deprecation, STRIDE/ASVS & article |
| `E1` | `v0.7.0-e1` | **0 Error Prone warnings**, BFF/CSRF/OIDC/JWT security tests, NetworkNT JSON Schema contracts, `SKIP LOCKED`/ShedLock concurrency & **94% PITest** |
| `E2` | `v0.8.0-e2` | Sites, asset models, meter history, WO tasks checklist, S3 presigned attachments, PM patch, quota enforcement (`429`), audit log & 65-case RBAC |
| `E3` | `v0.8.5-e3` | Authenticated 70/30 business k6 shift-change benchmark under forced PG17 RLS + `EXPLAIN (ANALYZE, BUFFERS)` verification |
| `E4` | `v0.9.0-e4` | Full modular industrial React UI (6 workspaces + WO Detail Drawer) with **92.39% Vitest v8 coverage** |
| `E5` | `v1.0.0-rc1` | Final integrated verification (**93.27% backend JaCoCo**, **94% PITest**, **92.39% frontend v8**, 100% CI green) |

## Verified Measurements (Golden Rule — Evidence Only)

> Every figure below is directly measured from executable tests or scripts in this repository. Production AWS billing and 90-day live plant pilot metrics remain intentionally unpopulated until deployed with real AWS credentials / a live plant.

| Metric | Measured Result | Verification Artifact |
|---|---|---|
| Backend Line Coverage (JaCoCo) | **93.27%** (`2,134 / 2,288` lines; `shared 97.6%`, `workorders 95.4%`, `preventive 95.2%`, `tenancy 91.3%`) | `backend/build.gradle.kts` (`>= 85%` gate) |
| Domain Mutation Score (PITest, Java 25 + JUnit 6) | **94%** (`46 / 49` mutants killed, `0` uncovered) | `backend/build.gradle.kts` (`pitest` task) |
| Frontend Line Coverage (Vitest v8) | **92.39%** (`8/8` test files, `12/12` suites) | `frontend/vite.config.ts` (`>= 80%` gate) |
| Static Analysis (Error Prone + NullAway JSpecify) | **0 errors, 0 warnings** across all `@NullMarked` packages | `backend/build.gradle.kts` |
| Inventory Race Invariant (2 threads, last unit) | **1,000 / 1,000** runs: exact 1 winner, 0 negative stock | `InventoryConcurrencyTest.java` (PG17) |
| Distributed Concurrency (`SKIP LOCKED` & ShedLock) | 4 workers × 200 outbox events: **0 duplicates**; 4 ShedLock contenders: **exact 1 winner** | `DistributedConcurrencyTest.java` (PG17) |
| CloudEvents JSON Schema Contracts (Draft 2020-12) | **4 / 4** persisted outbox event schemas validated via NetworkNT `3.0.9` | `CloudEventContractTest.java`, `contracts/events/` |
| PostgreSQL 17 RLS Coverage & Cross-Tenant Leak Suite | **100%** of `tenant_id` tables forced RLS; **0 leaks** (all cross-tenant requests return `404`, 0 rows mutated) | `RlsCoverageAndEnforcementTest.java`, `CrossTenantLeakTest.java`, `E2DomainExpansionTest.java` |
| RBAC Permission Matrix & BFF Security | **65 / 65** role × endpoint cases + CSRF 403 + OIDC/JWT + anti-spoofing green | `RbacPermissionMatrixTest.java`, `SecurityBffAndAuthTest.java` |
| Transactional Outbox Crash Recovery (50% crash rate) | **1,000 / 1,000** events delivered, **0 lost** | `F4ReliabilityIntegrationTest.java` |
| Authenticated 70/30 Business k6 Load Test (PG17 RLS, 30 VUs) | **13,755 reqs** (`457.3 req/s`), **0.00%** errors, **GET p95 = 6.87 ms**, **POST p95 = 8.02 ms** (local arm64) | [perf/k6/RESULTS.md](./perf/k6/RESULTS.md) |
| Local PostgreSQL 17 Backup & Restore DR Drill | **RTO = 805 ms** (`dump 349 ms` + `restore 456 ms`), `25/25` tables verified | [docs/runbooks/dr-drill-report.md](./docs/runbooks/dr-drill-report.md) |
| Pool & Silo Tenancy Isolation | **0 leaks** verified across both shared `POOL` DB and dedicated `SILO` PG17 DB | `PoolAndSiloIsolationTest.java` |
| Terraform IaC Validation (`prod` & `staging`, 10 modules) | `terraform fmt` + `terraform validate` + Checkov CI passed | `infra/terraform/` |

## Quickstart

```bash
# Full stack via Docker Compose (Postgres 17, Keycloak 26, OTel Collector, API, Web)
docker compose up --build

# Backend verification (Spotless, Error Prone + NullAway, Modulith verify, PG17 tests, JaCoCo >= 85%, PITest >= 85%)
cd backend && ./gradlew check pitest

# Frontend verification (TypeScript strict check, Vitest v8 coverage >= 80%, Vite build)
cd frontend && npm ci && npm run check
```

## License

MIT — see [LICENSE](./LICENSE).
