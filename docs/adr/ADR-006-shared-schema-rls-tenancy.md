# ADR-006: Shared Schema with `tenant_id` and PostgreSQL Row-Level Security

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F2

## Context

Multi-tenant SaaS platforms choose between database-per-tenant (silo), schema-per-tenant (bridge), and shared-schema with `tenant_id` (pool). G1 targets dozens to hundreds of mid-sized manufacturing plants under a tight infrastructure budget (≤ USD 100/month initially).

## Decision

We adopt **shared schema with mandatory `tenant_id` and PostgreSQL Row-Level Security (RLS)** as the default tenancy model (`POOL` tier), while documenting and implementing a routing extension (`AbstractRoutingDataSource`) to dedicated `SILO` databases for enterprise customers in F6.

## Consequences

- **Positive:** O(1) schema migrations; minimal RDS footprint; linear operational cost across hundreds of tenants.
- **Negative / Cost:** Shared compute introduces noisy-neighbor risk (mitigated by per-tenant Bucket4j rate limiting in F4 and Silo tier in F6); an RLS misconfiguration could cause cross-tenant exposure (mitigated by ADR-007 dual barriers and automated leak/coverage suites).
