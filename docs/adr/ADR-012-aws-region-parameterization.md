# ADR-012: Parameterized AWS Region (`us-east-1` / `mx-central-1`)

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F3

## Context

Manufacturing pilot plants in Mexico may prefer in-country data residency and lower round-trip latency (`mx-central-1`, Querétaro), whereas baseline SaaS hosting is cheapest in `us-east-1`.

## Decision

All Terraform root configurations parameterize `aws_region` (default `us-east-1`, validated allowlist including `mx-central-1`) with dynamic availability zone discovery (`data.aws_availability_zones`).

## Consequences

- **Positive:** Single IaC codebase supports both cost-optimized US hosting and Mexican data residency without code changes.
- **Negative / Cost:** Slight service/pricing variance between regions must be reviewed before flipping environments.
