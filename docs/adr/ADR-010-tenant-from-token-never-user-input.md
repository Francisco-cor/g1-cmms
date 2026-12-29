# ADR-010: Tenant Identity Derived Exclusively from Authenticated Principal

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F2

## Context

A classic SaaS vulnerability occurs when RLS is configured impeccably at the database layer, yet an API endpoint trusts a client-supplied `tenantId` header, path variable, or JSON field—allowing an authenticated user to switch organizations.

## Decision

- `tenant_id` and `role` are **never writable or overridable** through any user-facing API payload, query parameter, or header.
- The authenticated `G1Principal` (constructed from the BFF OIDC session or verified service-account JWT) is the sole source of `TenantContext` for HTTP requests.
- Cross-tenant resource lookups return **`404 Not Found`** (never `403 Forbidden`) to prevent resource existence enumeration across tenants.

## Consequences

- **Positive:** Eliminates horizontal privilege escalation via parameter tampering and prevents tenant resource oracle leaks.
- **Negative / Cost:** Background jobs (which have no HTTP principal) must explicitly iterate registered tenants using `TenantJobRunner`.
