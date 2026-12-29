# ADR-002: Java 25 LTS and Spring Boot 4

- **Status:** Accepted
- **Date:** 2026-12-28
- **Phase:** F1

## Context

The platform targets modern JVM production workloads and signals current ecosystem mastery across Java backend engineering roles.

## Decision

We adopt **Java 25 LTS** (Temurin) with **Spring Boot 4.2** (Spring Framework 7, Jakarta EE 11, Jackson 3, JSpecify null-safety annotations, and modular Spring Boot starters).

- Every package declares `@NullMarked` in `package-info.java`, verified at compile time with **Error Prone + NullAway**.
- JSON serialization uses Jackson 3 (`tools.jackson.*`) where Spring Boot 4 auto-configures it.
- Native Spring Framework 7 API versioning is adopted in F6.

## Consequences

- **Positive:** Compile-time null-safety aligned with Spring Framework 7's own JSpecify contracts; modern JVM runtime performance and virtual threads support; modular Boot 4 starters keep dependency graphs explicit.
- **Negative / Cost:** Fewer legacy Q&A snippets online; Jackson 3 package migration (`com.fasterxml.jackson` → `tools.jackson`) and modular test starters (`spring-boot-starter-webmvc-test`, `spring-boot-starter-flyway`) require pinning compatible third-party library versions.
- **Mitigation:** Pin all dependency versions explicitly in `build.gradle.kts` and verify continuously in CI.
