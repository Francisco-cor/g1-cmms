# OWASP ASVS Level 2 Control Matrix — G1 CMMS

| ASVS Ref | Control Requirement | Status | Implementation & Verification |
|---|---|---|---|
| **V1.2.2** | Architecture enforces strict separation between modules & trust boundaries | Implemented | Spring Modulith `ApplicationModules.verify()` (`ModularArchitectureTest`) |
| **V2.1 / V2.8** | Strong authentication delegated to hardened OIDC IdP with MFA capability | Implemented | Keycloak 26 Organizations (`infra/keycloak/g1-realm.json`) |
| **V3.2.1 / V3.4** | Session cookies use `HttpOnly`, `Secure`, `SameSite=Lax`, stored server-side | Implemented | Spring Session JDBC (`application.yml`, `V003`) |
| **V4.1.1 / V4.1.3** | Principle of least privilege; server-side access control on every endpoint | Implemented | `@PreAuthorize` + domain rules (`RbacPermissionMatrixTest`, 45-case CSV) |
| **V4.2.1** | Protection against IDOR & cross-tenant access | Implemented | Dual barrier: app scoping + `FORCE ROW LEVEL SECURITY` (`CrossTenantLeakTest`, `RlsCoverageAndEnforcementTest`) |
| **V4.2.2** | Anti-CSRF defenses on authenticated state-changing endpoints | Implemented | `CookieCsrfTokenRepository` + `X-XSRF-TOKEN` (`SecurityConfig.java`) |
| **V5.1 / V5.3** | Input validation & parameterized SQL queries (zero SQL injection) | Implemented | Jakarta Bean Validation + `JdbcClient` named bind parameters |
| **V6.2 / V6.4** | Encryption at rest (KMS/AES-256) and TLS 1.3 in transit; secrets outside code | Implemented | RDS KMS + S3 SSE + ALB `ELBSecurityPolicy-TLS13-1-2-2021-06` + AWS Secrets Manager |
| **V7.1 / V7.2** | Tamper-evident security & domain audit logging without leaking secrets | Implemented | Append-only `audit_log`, `work_order_events`, `stock_movements` |
| **V8.3** | Verifiable tenant data export & deletion upon offboarding | Implemented | `GET /api/v1/tenant/export` + `DELETE /api/v1/tenant/purge` (SHA-256 receipt) |
| **V10 / V14.2** | Supply-chain scanning, SBOM generation, IaC security checks, DAST | Implemented | Trivy (fail on CRITICAL), Syft CycloneDX SBOM, Checkov, Dependency Review, nightly ZAP DAST |
| **V13.1.4** | API rate limiting and idempotency protections | Implemented | Bucket4j per-tenant `429` + `Idempotency-Key` SHA-256 hash verification |
