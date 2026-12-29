# ADR-001: Modular Monolith with Spring Modulith

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F1

## Context

G1 is a multi-tenant CMMS maintained by a small team (initially a solo engineer) whose core domain operations span multiple subdomains within a single ACID transaction—for example, transitioning a work order to `COMPLETED` while issuing spare parts and updating stock levels, or generating preventive work orders idempotently from a meter reading.

## Decision

We structure G1 as a **modular monolith** enforced by **Spring Modulith 2.2**:

- Top-level modules: `tenancy`, `assets`, `workorders`, `preventive`, `inventory`, `reporting`, `integration`, `metering`.
- Each module exposes an explicit public API (root package facades, DTOs, and domain events) while keeping repositories, JPA entities, and implementation helpers in `internal` subpackages.
- `ApplicationModules.of(G1CmmsApplication.class).verify()` executes on every build to reject cyclic dependencies and illegal cross-module internal access.

## Consequences

- **Positive:** ACID transactions across `workorders` and `inventory` without distributed sagas; single deployable artifact; low operational overhead (fits the ≤ USD 100/month AWS budget); clear boundaries preserve a future extraction path.
- **Negative / Cost:** Independent per-module horizontal scaling is impossible.
- **Mitigation:** PostgreSQL I/O and lock contention will become the bottleneck long before application CPU; module boundaries + transactional outbox events already decouple `G2` (the AI companion) into a separate deployable service.
