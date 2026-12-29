# G1 CMMS — Multi-Tenant Maintenance Management Platform

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](./LICENSE)
[![Java](https://img.shields.io/badge/Java-25%20LTS-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-17-336791.svg)](https://www.postgresql.org/)

> Multi-tenant Computerized Maintenance Management System (CMMS) built across progressive engineering milestones (`F0` → `F6`) — from a university CRUD baseline to a modular monolith with forced PostgreSQL Row-Level Security, BFF OIDC auth, AWS Terraform IaC, transactional outbox, offline technician PWA, and Pool/Silo tenancy tiers.

- **Original Spanish Roadmap:** [G1_plataforma_mantenimiento.md](./G1_plataforma_mantenimiento.md)
- **Expanded Engineering Plan:** [IMPLEMENTATION_PLAN.md](./IMPLEMENTATION_PLAN.md)

## Architecture Highlights

- **Modular Monolith (Spring Modulith 2.2 + Spring Boot 4.2 + Java 25 LTS):** Enforced module boundaries (`tenancy`, `assets`, `workorders`, `preventive`, `inventory`, `reporting`, `integration`, `metering`) verified by `ApplicationModules.verify()`, with compile-time JSpecify `@NullMarked` + NullAway safety.
- **Domain Core:** Hierarchical asset tree with ETag optimistic locking, explicit finite-state Work Order transitions (`POST /transitions`) with append-only events, ISO 14224 failure taxonomy, calendar/meter PM scheduling with idempotent occurrences, and an immutable spare-parts movement ledger with atomic non-negative stock guards.
- **Dual-Barrier Multi-Tenancy:** Application tenant scoping + PostgreSQL 17 `FORCE ROW LEVEL SECURITY` under a non-owner `NOBYPASSRLS` role (`g1_app`), transaction-local `set_config('app.tenant_id', ?, true)`, plus Pool & Silo routing tiers.
- **Identity & Auth:** Keycloak 26 Organizations behind a Spring Security BFF (`HttpOnly; Secure; SameSite=Lax` session cookie in PostgreSQL, CSRF protection, zero tokens in browser JS) with RBAC + domain authorization.
- **Reliability & Operations:** Transactional outbox (CloudEvents → SNS/SQS for G2 AI companion), `Idempotency-Key` store, Bucket4j per-tenant rate limits, ShedLock job coordination, OpenTelemetry OTLP instrumentation, k6 load tests, SLO burn-rate alerts, runbooks, and DR drills.
- **Cloud IaC & Delivery:** Modular AWS Terraform (ECS Fargate Graviton, RDS PG17, ALB, S3, Secrets Manager, Budgets, S3 native state lock) and keyless GitHub Actions OIDC CI/CD.

## Phase Progression (Git History)

| Phase | Git Tag | Engineering Milestone |
|---|---|---|
| `F0` | `v0.0-university` | Simple Asset & WorkOrder CRUD, Flyway, PostgreSQL 17, React table & form |
| `F1` | `v0.1.0-f1` | Spring Modulith domain core, state machine, inventory ledger, OpenAPI 3.1, jqwik & concurrency tests |
| `F2` | `v0.2.0-f2` | Forced PostgreSQL RLS, Keycloak Organizations BFF, RBAC matrix, cross-tenant leak suite |
| `F3` | `v0.3.0-f3` | AWS Terraform IaC, OTel observability, hardened CI/CD, deterministic demo plant seeder |
| `F4` | `v0.4.0-f4` | SLOs, transactional outbox, Idempotency-Key, Bucket4j, ShedLock, k6 benchmarks, game day runbooks |
| `F5` | `v0.5.0-f5` | CSV bulk onboarding, QR asset labels, Offline Technician PWA, SES/WhatsApp adapters, export & DR drill |
| `F6` | `v0.6.0-f6` | Pool/Silo isolation tiers, metering & quotas, OpenFeature, API versioning, G2 contract, STRIDE/ASVS & article |

## Verified Local Measurements

> Following the project's Golden Rule, this table records only measurements executed and reproduced from scripts in this repository (updated as each phase completes).

| Metric | Status | Source |
|---|---|---|
| Inventory concurrency invariant (1,000 consecutive runs) | Pending F1 verification | `backend/src/test/.../InventoryConcurrencyTest.java` |
| Cross-tenant leak suite & 100% RLS table coverage | Pending F2 verification | `backend/src/test/.../CrossTenantLeakTest.java` |
| k6 local load test (before vs. after index/query tuning) | Pending F4 verification | `perf/k6/RESULTS.md` |
| Local PostgreSQL 17 backup & restore RTO drill | Pending F5 verification | `docs/runbooks/dr-drill-report.md` |
| AWS production 30-day billing & live plant pilot | Requires AWS account / plant deployment | `infra/terraform/`, `docs/pilot/` |

## Quickstart

```bash
# With Docker Compose (full stack)
docker compose up --build

# Or run backend & frontend locally against PostgreSQL 17
cd backend && ./gradlew check
cd frontend && npm ci && npm run check
```

## License

MIT — see [LICENSE](./LICENSE).
