# Security Policy

## Supported Versions

This repository is actively developed across phases `F0` through `F6`. Security fixes are applied directly to `main`.

## Reporting a Vulnerability

Please **do not** report security vulnerabilities through public GitHub issues.

Instead, report them via GitHub Private Vulnerability Reporting (Security Advisories) on this repository or contact the maintainer directly. Include:

- Affected component or endpoint (including whether it affects tenant isolation / RLS, BFF auth, or IaC).
- Minimal reproduction steps or test case.
- Assessed impact (especially any cross-tenant read/write vector).

## Security Baseline

- **Dual-layer tenant isolation:** Application-level tenant scoping + PostgreSQL `FORCE ROW LEVEL SECURITY` under a non-owner `NOBYPASSRLS` role.
- **Zero browser tokens:** OIDC/OAuth2 via Backend-for-Frontend (BFF) with `HttpOnly; Secure; SameSite=Lax` cookies and CSRF protection.
- **Keyless CI/CD:** GitHub Actions authenticates to AWS via OIDC federation; no long-lived static credentials.
- **Automated checks:** CodeQL, Trivy container scanning, Syft SBOMs, Checkov IaC scanning, and a cross-tenant leak test suite on every PR.
