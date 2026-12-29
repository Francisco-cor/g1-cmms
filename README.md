# G1 CMMS — Multi-Tenant Maintenance Management Platform

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)
[![Java](https://img.shields.io/badge/Java-25%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791.svg)](https://www.postgresql.org/)

> Multi-tenant Computerized Maintenance Management System (CMMS) engineered across progressive phases (`F0` → `F6`) — from a university CRUD baseline (`v0.0-university`) to a Spring Modulith modular monolith with forced PostgreSQL 17 Row-Level Security, Keycloak Organizations BFF, AWS Terraform IaC, transactional outbox, offline technician PWA, Pool/Silo tenancy tiers, and STRIDE/ASVS security governance.

- **Original Spanish Roadmap:** [G1_plataforma_mantenimiento.md](./G1_plataforma_mantenimiento.md)
- **Expanded Engineering Plan:** [IMPLEMENTATION_PLAN.md](./IMPLEMENTATION_PLAN.md)
- **Architecture Decision Records:** [ADR-001 through ADR-015](./docs/adr/)
- **Technical Deep-Dive Article:** [Multi-Tenancy con RLS en Spring Boot 4: Lo que realmente se rompe](./docs/articles/multi-tenancy-rls-spring-boot-4.md)

## Architecture Highlights

- **Modular Monolith (Spring Modulith 2.2 + Spring Boot 4.2 + Java 25 LTS):** Enforced boundaries across `tenancy`, `assets`, `workorders`, `preventive`, `inventory`, `reporting`, `integration`, `demo`, `pilot`, and `metering` verified by `ApplicationModules.verify()`, with compile-time JSpecify `@NullMarked` + Error Prone + NullAway.
- **Domain Core:** Hierarchical asset tree (`WITH RECURSIVE`) with ETag/`If-Match` (412), explicit finite-state Work Order transitions (`POST /transitions`) with append-only events, ISO 14224 failure taxonomy, calendar (RRULE) & meter preventive scheduling with idempotent occurrences, and an immutable spare-parts movement ledger with atomic non-negative stock guards.
- **Dual-Barrier Multi-Tenancy (Pool & Silo):** Application tenant scoping + PostgreSQL 17 `FORCE ROW LEVEL SECURITY` under non-owner `g1_app` (`NOBYPASSRLS`) with transaction-local `set_config('app.tenant_id', ?, true)`, plus `TenantRoutingDataSource` for enterprise dedicated Silo databases.
- **Identity & Auth:** Keycloak 26 Organizations (`infra/keycloak/g1-realm.json`) behind a Spring Security BFF (`HttpOnly; Secure; SameSite=Lax` cookies in Spring Session JDBC, CSRF protection, zero tokens in browser JS) with 5-role RBAC + domain rules.
- **Reliability & Field Ops:** Transactional outbox (CloudEvents 1.0 → SNS/SQS for G2), `Idempotency-Key` replay/conflict store, Bucket4j per-tenant rate limiter (`429` + `Retry-After`), ShedLock distributed scheduling, Micrometer OTLP, CSV bulk onboarding, SVG QR asset labels, Offline Technician PWA queue, and verifiable tenant purge.
- **Cloud IaC & Security:** 10 validated AWS Terraform modules (`infra/terraform/`, S3 native state lock, ECS Fargate Graviton with automatic circuit-breaker rollback, RDS PG17 KMS, AWS Budgets USD 80 alert), keyless GitHub OIDC deploy, STRIDE threat model, and OWASP ASVS Level 2 matrix.

## Phase Progression (Git Tags)

| Phase | Git Tag | Milestone |
|---|---|---|
| `F0` | `v0.0-university` | Simple Asset & WorkOrder CRUD, Flyway, PostgreSQL 17, React table & form |
| `F1` | `v0.1.0-f1` | Spring Modulith domain core, state machine, inventory ledger, OpenAPI 3.1, jqwik & 1,000x concurrency test |
| `F2` | `v0.2.0-f2` | Forced PostgreSQL 17 RLS (`g1_app`), Keycloak 26 BFF, 45-case RBAC matrix, cross-tenant leak suite |
| `F3` | `v0.3.0-f3` | Validated AWS Terraform IaC (prod/staging), keyless OIDC CI/CD, OTLP, deterministic 40-asset Demo Plant seeder |
| `F4` | `v0.4.0-f4` | SLO burn-rate alerts, transactional outbox, Idempotency-Key, Bucket4j, ShedLock, live k6 benchmark, 3 runbooks & simulated postmortem |
| `F5` | `v0.5.0-f5` | Bulk CSV onboarding, SVG QR labels, Offline Technician PWA, SES/WhatsApp Cloud API ports, JSON export, DR drill & LFPDPPP pilot kit |
| `F6` | `v0.6.0-f6` | Pool/Silo routing verified across 2 PG17 DBs, G2 suggestions contract, OpenFeature flags, metering & API v2 deprecation, STRIDE/ASVS & article |

## Verified Measurements (Golden Rule — Evidence Only)

> Every figure below is directly measured from executable tests or scripts in this repository. Production AWS billing and 90-day live plant pilot metrics remain intentionally unpopulated until deployed with real AWS credentials / a live plant.

| Metric | Measured Result | Verification Artifact |
|---|---|---|
| Inventory race invariant (2 threads, last unit) | **1,000 / 1,000** runs: exact 1 winner, 0 negative stock | `InventoryConcurrencyTest.java` (PG17) |
| Work order state machine & stock balance properties | **64/64** state pairs + **1,500** jqwik property tries green | `WorkOrderStateMachineTest.java`, `StockBalancePropertyTest.java` |
| Domain test coverage (`workorders`, `inventory`, `preventive`) | **≥ 80% line coverage** enforced by JaCoCo gate | `backend/build.gradle.kts` |
| PostgreSQL 17 RLS coverage & cross-tenant leak suite | **100%** of `tenant_id` tables forced RLS; **0 leaks** (all cross-tenant requests return `404`, 0 rows mutated) | `RlsCoverageAndEnforcementTest.java`, `CrossTenantLeakTest.java` |
| RBAC permission matrix | **45 / 45** role × endpoint cases + domain ownership rules green | `RbacPermissionMatrixTest.java`, `rbac-matrix.csv` |
| Transactional outbox crash recovery (50% injected crash rate) | **1,000 / 1,000** events delivered, **0 lost** | `F4ReliabilityIntegrationTest.java` |
| Local k6 load benchmark (Java 25 + Boot 4.2 + PG17, 50 VUs, 40s) | **21,818 reqs** (`544.9 req/s`), **0.00%** errors, **p95 = 5.84 ms** (local arm64) | [perf/k6/RESULTS.md](./perf/k6/RESULTS.md) |
| Local PostgreSQL 17 backup & restore DR drill | **RTO = 805 ms** (`dump 349 ms` + `restore 456 ms`), `25/25` tables verified | [docs/runbooks/dr-drill-report.md](./docs/runbooks/dr-drill-report.md) |
| Pool & Silo tenancy isolation | **0 leaks** verified across both shared `POOL` DB and dedicated `SILO` PG17 DB | `PoolAndSiloIsolationTest.java` |
| Terraform IaC validation (`prod` & `staging`, 10 modules) | `terraform fmt` + `terraform validate` passed (`Success! The configuration is valid.`) | `infra/terraform/` |

## Quickstart

```bash
# Full stack via Docker Compose (Postgres 17, Keycloak 26, OTel Collector, API, Web)
docker compose up --build

# Backend verification (Spotless, Error Prone + NullAway, Modulith verify, PG17 tests, JaCoCo >= 80%)
cd backend && ./gradlew check

# Frontend verification (TypeScript strict check, Vitest unit + offline PWA tests, Vite build)
cd frontend && npm ci && npm run check
```

## License

MIT — see [LICENSE](./LICENSE).
