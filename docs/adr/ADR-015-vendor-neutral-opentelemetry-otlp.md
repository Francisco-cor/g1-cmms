# ADR-015: Vendor-Neutral Observability via OpenTelemetry (OTLP)

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F3

## Context

Hard-coding proprietary APM SDKs (Datadog, New Relic) creates vendor lock-in and unpredictable cost growth.

## Decision

G1 emits metrics, traces, and structured logs using **Micrometer + OpenTelemetry OTLP** (`OTEL_EXPORTER_OTLP_ENDPOINT`), targeting Grafana Cloud (free tier) or AWS CloudWatch OTLP without application code changes.

## Consequences

- **Positive:** Switching observability backends requires changing only an environment variable; consistent traces across G1 and G2.
- **Negative / Cost:** Requires explicit OTLP collector/endpoint configuration in local and cloud environments.
