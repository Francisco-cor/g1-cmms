# ADR-009: Backend-for-Frontend (BFF) Session Cookies, Zero Tokens in Browser JS

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F2

## Context

Storing OAuth2 access or refresh tokens in browser `localStorage` or `sessionStorage` exposes them to XSS exfiltration. Current IETF OAuth 2.0 for Browser-Based Applications BCP recommends the Backend-for-Frontend (BFF) pattern.

## Decision

- Spring Security performs `oauth2Login` server-side against Keycloak.
- The React SPA authenticates using a server-managed session cookie (`HttpOnly; Secure; SameSite=Lax`) persisted in PostgreSQL via **Spring Session JDBC** (`spring_session*`).
- Mutating requests are protected by Synchronizer / Cookie CSRF tokens (`X-XSRF-TOKEN`).
- No OAuth tokens are ever returned to or stored in browser JavaScript.

## Consequences

- **Positive:** Eliminates token theft via XSS; supports immediate server-side session revocation; horizontally scalable across multiple ECS API tasks via shared PostgreSQL session store.
- **Negative / Cost:** Stateful session lookup on each browser request and explicit CSRF token handling.
