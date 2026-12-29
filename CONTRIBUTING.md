# Contributing to G1 CMMS

## Prerequisites

- **Java 25 LTS** (Temurin / OpenJDK 25)
- **Node.js 22+ / 24+** and `pnpm` (or `npm`)
- **PostgreSQL 17** (via Docker Compose or local PostgreSQL 17 cluster)
- **Terraform 1.10+** (for `infra/terraform`)
- **k6** (for `perf/k6`)

## Local Verification

```bash
# Backend: compile, Spotless format check, NullAway, Modulith verify, PG17 integration tests, JaCoCo
cd backend
./gradlew check

# Frontend: typecheck, lint, unit tests, production build
cd frontend
npm run check
```

## Commit & Architecture Conventions

- Follow [Conventional Commits](https://www.conventionalcommits.org/) (`feat:`, `fix:`, `docs:`, `infra:`, `test:`, `chore:`).
- Record significant architectural decisions as ADRs in `docs/adr/`.
- Never fabricate metrics: every performance, availability, or cost figure cited in documentation must come from a reproducible run committed in the repository.
- Maintain strict module boundaries verified by Spring Modulith `ApplicationModules.verify()`.
- Every tenant-scoped table MUST have `tenant_id NOT NULL`, `ENABLE ROW LEVEL SECURITY`, `FORCE ROW LEVEL SECURITY`, and both `USING` and `WITH CHECK` policies.
