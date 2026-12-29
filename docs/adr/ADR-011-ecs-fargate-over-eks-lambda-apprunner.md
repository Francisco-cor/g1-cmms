# ADR-011: Compute on AWS ECS Fargate (Graviton ARM64)

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F3

## Context

We need to host two stateless services (`api` × 2 tasks, `keycloak` × 1 task) plus one-shot Flyway migrations within a ≤ USD 100/month production budget.

## Decision

We deploy on **AWS ECS Fargate (ARM64 / Graviton)** with `deployment_circuit_breaker { enable = true, rollback = true }`, rejecting EKS, AWS Lambda, and App Runner:

- **App Runner:** Stopped onboarding new customers on April 30, 2026; AWS recommends ECS Express Mode / Fargate.
- **EKS:** ~USD 73/month for the control plane alone—unjustifiable for 2 services.
- **Lambda:** Penalizes Spring Boot JVM cold starts and stateful BFF session cookies.

## Consequences

- **Positive:** ~20% compute savings with Graviton ARM64; built-in automatic rollback on failed health checks; zero node patching.
- **Negative / Cost:** Less Kubernetes signal on paper; consciously deferred out of G1 scope.
