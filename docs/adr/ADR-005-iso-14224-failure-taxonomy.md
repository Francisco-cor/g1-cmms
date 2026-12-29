# ADR-005: ISO 14224-Inspired Failure Taxonomy

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F1

## Context

Free-text failure descriptions ("motor broke", "no arranca") make reliability analytics (MTBF by failure mode) impossible and degrade downstream AI diagnostics in G2.

## Decision

We maintain a per-tenant catalog inspired by **ISO 14224** with four structured dimensions:

- **Failure Mode** (`failure_modes`) — observable symptom (e.g., `FM-VIB`: Excessive vibration)
- **Failure Cause** (`failure_causes`) — root cause (e.g., `FC-LUB`: Insufficient lubrication)
- **Failure Mechanism** (`failure_mechanisms`) — physical degradation process (e.g., `MECH-WEAR`: Mechanical wear)
- **Remedy** (`failure_remedies`) — corrective action applied (e.g., `REM-REPL`: Bearing replacement)

Work orders reference these taxonomy IDs upon completion/closure.

## Consequences

- **Positive:** Enables structured MTBF/MTTR reporting by failure mode and supplies high-signal structured events to G2.
- **Negative / Cost:** Adds onboarding effort for plants to adopt or customize codes.
- **Mitigation:** Seed sensible default ISO 14224 starter catalogs during tenant provisioning.
