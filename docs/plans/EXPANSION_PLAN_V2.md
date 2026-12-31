# G1 CMMS — Plan de Expansión y Pruebas Avanzadas (v2 · Fases E1–E5)

> Basado en la auditoría real del estado actual (`v0.6.0-f6`, 133+ pruebas verdes en PG17, CI verde en GitHub Actions). Este plan cierra los huecos de cobertura y modelo de datos detectados, eleva el rigor de pruebas a nivel Staff/Principal y transforma la interfaz React en un cliente CMMS industrial completo.

---

## 1. Diagnóstico Actual (Evidencia Medida)

### Cobertura JaCoCo actual por paquete (`v0.6.0-f6`)
| Paquete | Líneas | Ramas | Brecha principal detectada |
|---|---:|---:|---|
| `com.g1.cmms.shared` | 59.5% | 0.0% | Faltan tests de `MethodArgumentNotValidException` (400) e `IllegalArgumentException` |
| `com.g1.cmms.tenancy` | 78.3% | 37.5% | Faltan tests reales de `OidcUser`, `Jwt` (G2), CSRF sin token (403), `/auth/me`, `runForEachTenant` y `audit_log` |
| `com.g1.cmms.preventive.internal` | 81.4% | 61.7% | Falta concurrencia real de **ShedLock**, múltiples buckets de medidor y pausa/edición de planes |
| `com.g1.cmms.workorders.internal` | 84.5% | 77.4% | `work_order_tasks` existe en SQL pero sin API/reglas; faltan adjuntos y asignación directa |
| `com.g1.cmms.assets.internal` | 91.6% | 57.3% | `sites` y `asset_models` existen en `V002` sin endpoints; falta historial `GET /meters/{id}/readings` |
| `com.g1.cmms.integration` | 88.9% | 57.1% | Falta validación real contra `contracts/events/*.v1.json` y concurrencia `SKIP LOCKED` de workers |

### Brechas técnicas y de producto detectadas
1. **14 warnings de Error Prone** (`StringCaseLocaleUsage`, `DefaultCharset`, `StringSplitter`, `InconsistentCapitalization`) que podemos reducir a **0 warnings**.
2. **Pruebas de mutación (PIT)** previstas en la estrategia de pruebas de `G1_plataforma_mantenimiento.md` aún no configuradas.
3. **Benchmark k6 actual** midió `/actuator/health` e `/actuator/info`; falta un perfil de carga **autenticado sobre endpoints reales de negocio** (`/api/v1/assets`, `/api/v1/work-orders`, `/api/v1/reports/kpis`) con RLS activo en PG17.
4. **Cuotas de tenant (`tenant_quotas`)** existen en `V005` pero aún no bloquean (`429/402`) cuando un tenant rebasa su límite mensual.
5. **Frontend React**: actualmente cubre vistas básicas de listado/creación, pero aún no expone en la UI el árbol interactivo de activos, visor/descarga de QR SVG, drawer de detalle de orden (eventos, checklist de tareas, refacciones, sugerencias IA de G2), importador CSV con reporte de errores, panel offline PWA ni panel de metering/auditoría.

---

## 2. Roadmap de Expansión (Fases E1 → E5)

### E1 · Endurecimiento de Calidad, Cero Warnings y Pruebas de Seguridad/Contrato (`v0.7.0-e1`)
**Objetivo:** Llevar la calidad estática y las pruebas de seguridad, concurrencia distribuida y contratos a estándar de producción crítico.

- **Cero warnings en compilación:** Corregir los 14 warnings de Error Prone (`Locale.ROOT`, `StandardCharsets.UTF_8`, `Pattern`/`split` seguro, nombres de parámetros) y fallar CI en nuevos warnings críticos.
- **Pruebas de Seguridad BFF / OIDC / JWT / CSRF (`SecurityBffAndAuthTest`):**
  - `POST` sin token CSRF → `403 Forbidden` (RFC 9457); con cookie `XSRF-TOKEN` + header `X-XSRF-TOKEN` → `201`.
  - Autenticación simulada con `OidcUser` (Keycloak Organizations) y `Jwt` (cuenta de servicio G2 con `scope: suggestions:write`).
  - Verificación de `/api/v1/auth/me` (devuelve `subject`, `tenantId`, `role` y **cero** tokens/credenciales).
  - Intento de spoofing (`X-Tenant-Id` header o `tenantId` en JSON) completamente ignorado (ADR-010).
  - Persistencia real de sesiones en `spring_session` (PostgreSQL 17).
- **Pruebas de Validación & Problem Details (`ProblemDetailsValidationTest`):**
  - Cobertura 100% de `GlobalExceptionHandler` (`400` Bean Validation con mapa `errors`, `400` `IllegalArgumentException`, `404`, `409`, `412`, `422`, `429`).
- **Contract Testing Real con JSON Schema (`CloudEventContractTest`):**
  - Agregar `com.networknt:json-schema-validator` en `testImplementation`.
  - Serializar eventos reales emitidos por `OutboxService` (`WorkOrderCreated`, `WorkOrderCompleted`, `PartBelowReorderPoint`, `TenantDeleted`) y validarlos contra `contracts/events/*.v1.json`.
- **Concurrencia Distribuida (`DistributedConcurrencyTest`):**
  - **Outbox `FOR UPDATE SKIP LOCKED`:** 4 hilos ejecutando `flushPendingForTenant()` simultáneamente sobre 200 eventos → exactamente 200 publicaciones totales, **0 duplicados**.
  - **ShedLock:** 4 hilos intentando adquirir el lock `pm_generator_job` en paralelo contra PG17 → exactamente **1 ganador**.
- **Mutation Testing con PIT (`info.solidsoft.pitest`):**
  - Configurar tarea Gradle `pitest` sobre `com.g1.cmms.workorders.*` y `com.g1.cmms.inventory.*`, ejecutarla y publicar reporte/score en el repo + workflow semanal `.github/workflows/weekly-pitest.yml`.

**Criterios de salida E1:**
- `0` warnings de Error Prone en `compileJava`.
- Cobertura JaCoCo ≥ **90% líneas** global (≥ 85% en `tenancy` y `shared`).
- `CloudEventContractTest`, `SecurityBffAndAuthTest` y `DistributedConcurrencyTest` 100% verdes en PG17.
- Reporte PIT generado con mutation score medido y documentado.

---

### E2 · Expansión del Dominio Backend (Checklists, Multi-Sitio, Adjuntos S3 y Cuotas) (`v0.8.0-e2`)
**Objetivo:** Completar el 100% de las entidades del esquema `V002`–`V005` y capacidades operativas reales de planta.

- **Migración `V006__e2_attachments_and_enhancements.sql` (expand-only + `FORCE ROW LEVEL SECURITY`):**
  - Tabla `work_order_attachments(id, tenant_id, work_order_id, file_name, content_type, size_bytes, s3_key, uploaded_by, created_at)` con `ENABLE` + `FORCE ROW LEVEL SECURITY` y grant a `g1_app`.
- **Módulo `assets` (completando jerarquía y puente a manuales G2):**
  - `GET/POST /api/v1/sites` (sitios / plantas por tenant).
  - `GET/POST /api/v1/asset-models` (fabricante + modelo, llave para manuales en G2).
  - `GET /api/v1/meters/{id}/readings?limit=50` (historial de telemetría).
- **Módulo `workorders` (operación de campo completa):**
  - `GET/POST /api/v1/work-orders/{id}/tasks` y `PATCH /api/v1/work-orders/{id}/tasks/{taskId}` (marcar tareas de checklist `done`/`undone` con `done_by` y `done_at`).
  - `PATCH /api/v1/work-orders/{id}` (re-asignar técnico, actualizar prioridad o `dueAt` sin permitir tocar `status` ni `tenant_id`).
  - `POST /api/v1/work-orders/{id}/attachments/presign` + `GET /api/v1/work-orders/{id}/attachments` (valida MIME allowlist `image/jpeg`, `image/png`, `application/pdf`, límite 10 MB, prefijo estricto `tenants/{tenantId}/work-orders/{woId}/...`, y registra `STORAGE_MB` en metering).
- **Módulo `preventive`:**
  - `PATCH /api/v1/pm-plans/{id}` (activar/pausar plan, ajustar `leadDays` o `rrule`).
- **Módulo `metering` + `tenancy`:**
  - `QuotaEnforcementService`: aplica límites de `tenant_quotas` (`max_work_orders_month`, `max_ai_calls_month`), devolviendo `429 Quota Exceeded` (RFC 9457) al exceder la cuota del plan.
  - `GET/PUT /api/v1/metering/quotas` (`ADMIN`) y `GET /api/v1/audit-log?limit=50` (`ADMIN`).
- **Actualización de `openapi/openapi.yaml` + Suite de fuga cruzada extendida:**
  - Agregar todos los nuevos endpoints a `openapi/openapi.yaml`, `rbac-matrix.csv` y `CrossTenantLeakTest` (0 fugas garantizadas en sites, asset-models, tasks, attachments, quotas y audit-log).

**Criterios de salida E2:**
- `RlsCoverageAndEnforcementTest` al **100%** incluyendo `work_order_attachments`.
- `CrossTenantLeakTest` ampliado a todos los nuevos endpoints (`404`, 0 filas mutadas).
- `RbacPermissionMatrixTest` ampliado (60+ combinaciones).
- `ModularArchitectureTest` (`ApplicationModules.verify()`) verde sin ciclos.

---

### E3 · Benchmark k6 Real de Carga de Negocio (Antes / Después con RLS) (`v0.8.5-e3`)
**Objetivo:** Reemplazar el benchmark básico de `/actuator/health` por una prueba de carga realista **70% lectura / 30% escritura** sobre endpoints autenticados de negocio con RLS activo y datos reales de `DemoPlantSeeder`.

- **Perfil de benchmark seguro (`bench`):**
  - Activable **únicamente** con `SPRING_PROFILES_ACTIVE=bench` (deshabilitado por defecto y bloqueado si `oidc-enabled=true`) que provee un filtro de autenticación determinística por token de benchmark firmado localmente para `10` tenants sembrados con 400 activos y 360+ órdenes.
- **Escenario `perf/k6/business-shift-change.js`:**
  - 70% lecturas: `GET /api/v1/assets`, `GET /api/v1/work-orders?status=IN_PROGRESS`, `GET /api/v1/reports/kpis`, `GET /api/v1/parts`.
  - 30% escrituras: `POST /api/v1/work-orders` (con `Idempotency-Key`), `POST /api/v1/meters/{id}/readings`, `POST /api/v1/work-orders/{id}/transitions`.
- **Ejecución medida local (PG17 + Java 25):**
  - Medir y publicar `p50`, `p95`, `p99`, throughput (`req/s`), tasa de error y plan `EXPLAIN ANALYZE` de las consultas críticas en `perf/k6/RESULTS.md` (y optimizar cualquier cuello de botella detectado con índices/tuning real).

---

### E4 · Expansión del Frontend React + TypeScript a Aplicación CMMS Completa (`v0.9.0-e4`)
**Objetivo:** Pasar de un prototipo tabular a una interfaz industrial limpia, modular y completamente probada que consuma **todas** las capacidades F1–F6 + E2.

- **Arquitectura Frontend modular (`frontend/src/`):**
  - `styles/app.css`: diseño industrial limpio (paleta slate/amber/emerald, badges de estado y criticidad A/B/C, layout responsivo para tablet/móvil de técnicos).
  - `api/types.ts` y `api/client.ts`: ampliados con `sites`, `assetModels`, `tasks`, `attachments`, `suggestions`, `imports`, `qr`, `metering`, `auditLog`, `export`.
  - **Componentes dedicados (`frontend/src/components/`):**
    - `WorkOrdersView.tsx` + `WorkOrderDetailDrawer.tsx`: lista filtrable por estado + drawer con máquina de estados, checklist interactivo de tareas, timeline de `work_order_events`, consumo de refacciones (`RESERVE/ISSUE/RELEASE`) y panel de **Sugerencias IA de G2** (Aceptar / Rechazar).
    - `AssetsTreeView.tsx`: vista jerárquica recursiva (`Site → Line → Press → Aux`), creación de sitios/modelos/activos y modal de **Etiqueta QR SVG imprimible** + descarga.
    - `InventoryView.tsx`: catálogo de refacciones, ubicaciones, recepción de stock y visor del **libro inmutable de movimientos**.
    - `PreventiveView.tsx`: planes `CALENDAR`/`METER`, vista previa de fechas RRULE y botón "Generar vencidos".
    - `FieldOpsView.tsx`: consola **PWA Offline** (estado online/offline, cola local con `Idempotency-Key`, sincronización manual con tabla de conflictos 409) + **Importador CSV** (activos/refacciones con tabla de errores por fila).
    - `PlatformAdminView.tsx`: KPIs de confiabilidad (MTTR, MTBF, PM compliance, fallas ISO 14224), panel de **Metering & Quotas** (uso vs cuota, costo unitario, flags OpenFeature), botón de **Exportar JSON del Tenant** y tabla de **Audit Log**.
- **Suite de pruebas Frontend (Vitest + Testing Library + Coverage):**
  - Pruebas unitarias y de integración UI para cada módulo (`client.test.ts` incluyendo CSRF y RFC 9457 `ApiError`, `WorkOrdersView.test.tsx`, `AssetsTreeView.test.tsx`, `FieldOpsView.test.tsx`, `PlatformAdminView.test.tsx`, `offlineQueue.test.ts`).
  - Agregar `@vitest/coverage-v8` y gate de cobertura ≥ **80%** en `frontend/package.json` y CI.

---

### E5 · Verificación Integral, Documentación y Release `v1.0.0-rc1`
- Ejecutar `./gradlew spotlessCheck check pitest` (local PG17), `npm run check` (con coverage) y `terraform validate`.
- Actualizar `README.md`, `IMPLEMENTATION_PLAN.md` y diagramas Spring Modulith con las métricas reales medidas (cobertura JaCoCo, PIT mutation score, benchmark k6 autenticado de negocio, cobertura Vitest).
- Dividir todo en commits semánticos por fase (`E1` → `E5`), etiquetar `v0.7.0-e1`, `v0.8.0-e2`, `v0.8.5-e3`, `v0.9.0-e4`, `v1.0.0-rc1`, pushear a `main` y confirmar **GitHub Actions CI 100% verde**.

---

## 3. Resumen de Entregables Esperados

| Dimensión | Antes (`v0.6.0-f6`) | Meta (`v1.0.0-rc1`) |
|---|---|---|
| Warnings Error Prone | 14 | **0** |
| Cobertura JaCoCo global | ~86% líneas | **≥ 90% líneas** (`tenancy` & `shared` ≥ 85%) |
| Pruebas de mutación (PIT) | No configuradas | **Activas en `workorders` e `inventory` + CI semanal** |
| Contract testing eventos | Aserciones manuales | **Validación real JSON Schema (NetworkNT)** |
| Concurrencia distribuida | Solo inventario (1,000x) | **Inventario + Outbox `SKIP LOCKED` + ShedLock** |
| Benchmark k6 | `/actuator/health` | **70/30 lectura/escritura autenticado con RLS en PG17** |
| Cobertura UI Frontend | 3 tests básicos | **20+ tests Vitest/RTL + cobertura ≥ 80%** |
| Cobertura funcional UI | 5 listas básicas | **Drawer WO + Tasks + G2 IA + QR + CSV + Offline PWA + Metering/Audit** |
