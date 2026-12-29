# ADR-013: No NAT Gateway in Baseline Production Topology

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F3

## Context

A single AWS NAT Gateway costs ~USD 32/month fixed before data processing charges—nearly a third of our USD 100/month production budget.

## Decision

ECS Fargate tasks run in public subnets with `assign_public_ip = true` for outbound pulls (ECR, Secrets Manager, OTLP) while inbound traffic is **strictly restricted by Security Groups** to accept connections **only from the ALB security group** on the application port. RDS remains in isolated private subnets with zero public IP access.

## Consequences

- **Positive:** Saves ~USD 32–64/month (1–2 AZs), keeping total estimated monthly spend near ~USD 100.
- **Negative / Cost:** Larger theoretical network surface if a security group is misconfigured.
- **Mitigation:** Checkov IaC scanning enforces non-public RDS and strict SG ingress rules on every PR; adding VPC Interface Endpoints or a NAT Gateway is a one-variable toggle when revenue justifies it.
