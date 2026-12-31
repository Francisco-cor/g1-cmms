# G1 CMMS Documentation Index

All project documentation—other than standard repository root files (`README.md`, `LICENSE`, `CONTRIBUTING.md`, `SECURITY.md`)—is organized under `docs/`.

## Plans & Roadmaps (`docs/plans/`)

- **[NEXT_LEVEL_IMPLEMENTATION_PLAN.md](./plans/NEXT_LEVEL_IMPLEMENTATION_PLAN.md)** — Detailed English implementation plan (`N1` → `N4`, targeting `v1.0.0` GA through `v2.0.0`) addressing the `v1.0.0-rc1` audit findings, real cloud/field adapters, industrial PWA architecture, observability, and CMMS v2 differentiators.
- **[IMPLEMENTATION_PLAN.md](./plans/IMPLEMENTATION_PLAN.md)** — Historical F0 → F6 engineering blueprint.
- **[EXPANSION_PLAN_V2.md](./plans/EXPANSION_PLAN_V2.md)** — Historical E1 → E5 expansion & quality hardening plan (`v0.6.0-f6` → `v1.0.0-rc1`).
- **[G1_plataforma_mantenimiento.md](./plans/G1_plataforma_mantenimiento.md)** — Original Spanish product vision and progressive phase specification.

## Architecture & Decisions

- **[Architecture Decision Records (`docs/adr/`)](./adr/)** — `ADR-001` through `ADR-015` covering Spring Modulith, Java 25 / Spring Boot 4, WO state machine, inventory ledger, ISO 14224 taxonomy, PostgreSQL 17 RLS, Keycloak Organizations BFF, ECS Fargate, region parameterization, Flyway expand/contract, and OpenTelemetry.
- **[Spring Modulith Diagrams (`docs/architecture/modulith/`)](./architecture/modulith/)** — Generated component and module boundary PlantUML/AsciiDoc documentation.
- **[Technical Articles (`docs/articles/`)](./articles/)** — Deep-dive engineering write-up: [Multi-Tenancy with RLS in Spring Boot 4](./articles/multi-tenancy-rls-spring-boot-4.md).

## Security, Reliability & Operations

- **[Security (`docs/security/`)](./security/)** — [STRIDE Threat Model](./security/THREAT_MODEL.md) and [OWASP ASVS Level 2 Matrix](./security/OWASP_ASVS_L2.md).
- **[SLOs (`docs/slo/`)](./slo/slos.yaml)** — Availability, latency, and error-budget burn-rate alert specifications.
- **[Runbooks (`docs/runbooks/`)](./runbooks/)** — Operational response guides (ECS crash under load, RDS pool exhaustion, secret revocation/rotation) and [PostgreSQL 17 DR Drill Report](./runbooks/dr-drill-report.md).
- **[Postmortems (`docs/postmortems/`)](./postmortems/)** — Simulated Game Day blameless postmortem.

## Pilot & Compliance Kit (`docs/pilot/`)

- **[1-Page Pilot Agreement](./pilot/PILOT_AGREEMENT_1PAGE.md)**
- **[LFPDPPP Privacy Notice](./pilot/AVISO_PRIVACIDAD_LFPDPPP.md)**
- **[Case Study Template](./pilot/CASE_STUDY_TEMPLATE.md)**
