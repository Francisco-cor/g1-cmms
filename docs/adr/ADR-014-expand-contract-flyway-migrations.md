# ADR-014: Expand/Contract Flyway Migrations as One-Shot ECS Task

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F3

## Context

Running Flyway automatically inside every booting API container causes lock contention during rolling updates and couples schema migration failure to application startup loops.

## Decision

1. Production deployments execute Flyway via a dedicated **one-shot ECS Fargate task** (`flyway-migrate`) running under the `g1_owner` DDL role *before* updating the `api` ECS service.
2. Application containers run under `g1_app` (non-owner, no DDL privileges) with `spring.flyway.enabled=false` in prod.
3. Every migration follows **expand/contract** discipline: never drop or rename a column still read by version `N-1` so ECS automatic circuit-breaker rollbacks remain 100% compatible with the migrated schema.

## Consequences

- **Positive:** Zero-downtime rolling updates; safe instant rollback via ECS circuit breaker; least-privilege runtime DB credentials.
- **Negative / Cost:** Breaking schema changes take two deployments (expand → migrate reads → contract).
