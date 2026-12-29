# ADR-008: Identity Provider — Keycloak 26 with Organizations

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F2

## Context

Industrial plants frequently require federation with existing corporate Active Directory / Entra ID / SAML or on-premises deployment options.

## Decision

We adopt **Keycloak 26 with Organizations**:

- Single realm (`g1-cmms`) with one Keycloak Organization per tenant (`tenant_id` UUID mapped into ID/access tokens via protocol mapper).
- Service-to-service access (e.g., G2 AI companion) uses OAuth2 Client Credentials with explicit scope (`suggestions:write`) and tenant claim.
- Alternatives considered: AWS Cognito (cheaper, managed, lower portability), Auth0/Clerk (fast start, high per-MAU cost at scale).

## Consequences

- **Positive:** Industry-standard OIDC/SAML federation; portable between AWS and on-prem plants; zero vendor lock-in.
- **Negative / Cost:** Operational overhead of running a Keycloak ECS task (~USD 25–30/month) and handling upgrades. Cognito remains documented as fallback Route B if budget pressure demands it.
