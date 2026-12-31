# G1 · Plataforma de mantenimiento multi-tenant (CMMS) — plan por fases

Java 25 + Spring Boot 4 · React + TypeScript · PostgreSQL · AWS (Terraform)
Versión 1 · 2026-12-11 · Acompaña a `G2_asistente_ia.md` (mismo producto, dos repos)

---

## 0. Encuadre

**Qué es.** Un CMMS multi-tenant: activos con jerarquía, órdenes de trabajo con máquina de estados, mantenimiento preventivo por calendario y por medidor, inventario de refacciones con libro de movimientos, KPIs de mantenimiento (MTTR, MTBF, cumplimiento de preventivos). G1 es la fuente de verdad; G2 (IA) consume eventos y regresa *sugerencias* que un humano acepta.

**A quién le habla.** Backend de producto Java/React en nearshore USD (Confiz, Helpware, _coderio, Globant), SaaS B2B, y plantas/proveedores de MES en México. SDE II / mid como objetivo realista; evidencia de dueño de servicio para abrir conversaciones senior.

**Supuestos (cámbialos si no aplican).**
- 25 h/semana efectivas. Las semanas de cada fase están a ese ritmo.
- Presupuesto AWS ≤ USD 100/mes en producción, con alarma en AWS Budgets a USD 80.
- Escribes a mano el núcleo de dominio, la tenencia y los ADRs. Un agente puede hacer el resto, pero en entrevista te van a pedir explicar cualquier módulo.

**Regla de oro.** Ningún número entra al CV hasta que está medido y publicado en el repo (README, reporte de k6, dashboard). Las viñetas de abajo traen `[X]` donde va el número real.

**Escalera de nivel.**

| Fase | Nivel que demuestra | Semanas | Entregable que se puede ver |
|---|---|---|---|
| F0 | Universitario | 0.5 | CRUD local con docker-compose |
| F1 | Junior sólido | 2 | Dominio rico, OpenAPI, Testcontainers |
| F2 | Mid | 2 | Multi-tenant con RLS + OIDC/BFF + RBAC, suite de fuga entre tenants |
| F3 | Mid+ / SDE II | 2.5 | URL pública en AWS con Terraform, CI/CD con OIDC, rollback probado |
| F4 | SDE II fuerte | 2 | SLO medido, prueba de carga antes/después, outbox, game day + runbook |
| F5 | Senior (operación) | 12 calendario, ~4 h/sem | Piloto con planta real, incidente real, RPO/RTO medidos |
| F6 | Senior+ | 3 | Modelo de amenazas, metering por tenant, tiers de aislamiento, versionado de API |

Total de trabajo enfocado: ~12 semanas + piloto en paralelo. **Con lo que tienes en 2 meses llegas a F3 completo y F4 parcial.** Empieza a aplicar en cuanto F3 esté vivo; no esperes a F6.

---

## F0 · Proyecto universitario (0.5 semana)

**Meta.** Tener el punto de partida que todo el mundo tiene, a propósito, para que el delta de cada fase sea visible en el historial de git.

**Alcance.** Spring Boot 4, una entidad `Asset` y una `WorkOrder` con CRUD, JPA, PostgreSQL en docker-compose, Flyway, React con una tabla y un formulario. Sin auth, sin tenants.

**Criterio de salida.** `docker compose up` levanta todo; tag `v0.0-university`.

**Para qué sirve.** Nada en el CV. Sirve en la entrevista: "este fue el commit inicial; esto es lo que cambié y por qué".

---

## F1 · Dominio sólido (2 semanas) — junior bien hecho

**Meta.** Que el modelo de dominio aguante preguntas de diseño. Aquí se decide si G1 es "otro CRUD" o un producto.

### Arquitectura (ADRs)

- **ADR-001 Monolito modular, no microservicios.** Módulos con Spring Modulith: `assets`, `workorders`, `preventive`, `inventory`, `tenancy`, `reporting`, `integration`. `ApplicationModules.verify()` en las pruebas impide dependencias cíclicas y acceso a internos. *Por qué:* un equipo de uno, un dominio con transacciones que cruzan módulos (cerrar orden + consumir refacción). Microservicios agregarían consistencia eventual sin beneficio. *Costo:* escalado por módulo imposible; se mitiga porque el cuello de botella real será la BD.
- **ADR-002 Java 25 LTS + Spring Boot 4.** Boot 4 (Spring Framework 7, Jakarta EE 11, Jackson 3, null-safety con JSpecify). *Por qué:* es lo actual y las vacantes que piden Java 17/21 lo leen como "al día". *Costo:* menos respuestas en Stack Overflow; Jackson 3 cambia paquetes (`tools.jackson`). Saber explicar esa migración es pregunta de entrevista por sí misma.
- **ADR-003 Estados de orden como máquina explícita, transiciones como comandos.** `POST /work-orders/{id}/transitions {to}` en lugar de `PATCH status`. Cada transición valida precondiciones y escribe en `work_order_events` (append-only).
- **ADR-004 Inventario como libro de movimientos.** `stock_movements` inmutable; `stock_levels` se actualiza en la misma transacción con `UPDATE … SET qty = qty - :n WHERE qty >= :n` (0 filas = sin stock). *Por qué:* auditoría y reconstrucción; evita stock negativo sin bloqueos largos.
- **ADR-005 Taxonomía de fallas inspirada en ISO 14224** (modo, causa, mecanismo, remedio) con catálogo por tenant. Es lo que permite MTBF por modo de falla y le da a G2 datos útiles.

### Modelo de datos (núcleo)

```
tenants(id, slug, name, plan, created_at)
sites(id, tenant_id, name)
assets(id, tenant_id, site_id, parent_id, code, name, asset_model_id, serial,
       criticality[A|B|C], status, created_at, version)            -- jerarquía: sitio/área/línea/equipo/componente
asset_models(id, tenant_id, manufacturer, model)                   -- llave para mapear manuales en G2
meters(id, tenant_id, asset_id, unit) ; meter_readings(meter_id, value, read_at)
work_orders(id, tenant_id, number, asset_id, type[CORRECTIVE|PREVENTIVE|INSPECTION],
            priority, status, requested_by, assigned_to, due_at, started_at, completed_at,
            failure_mode_id, cause_id, remedy_id, downtime_min, version)
work_order_events(id, tenant_id, work_order_id, from_status, to_status, actor, at, note)
work_order_tasks(id, work_order_id, seq, description, done, done_by, done_at)
pm_plans(id, tenant_id, asset_id, trigger[CALENDAR|METER], rrule, meter_id, every_units,
         lead_days, task_template jsonb, next_due_at, active)
pm_occurrences(pm_plan_id, due_key, work_order_id)  UNIQUE(pm_plan_id, due_key)  -- idempotencia
parts(id, tenant_id, sku, name, unit, reorder_point) ; stock_locations(id, tenant_id, name)
stock_levels(part_id, location_id, qty, reserved) ; stock_movements(id, tenant_id, part_id,
            location_id, qty, reason[RECEIPT|ISSUE|ADJUST|RESERVE|RELEASE], work_order_id, actor, at)
counters(tenant_id, name, value)                                   -- folio por tenant: UPDATE … RETURNING
```

Estados de orden: `REQUESTED → APPROVED → SCHEDULED → IN_PROGRESS ⇄ ON_HOLD(PARTS|ACCESS) → COMPLETED → CLOSED`, con `CANCELLED` desde cualquiera antes de `COMPLETED`.

### API (v1, OpenAPI primero)

```
GET/POST        /api/v1/assets            (paginación por cursor, filtros)
GET/PATCH       /api/v1/assets/{id}        (ETag + If-Match → 412 en conflicto)
GET             /api/v1/assets/{id}/tree
GET/POST        /api/v1/work-orders
POST            /api/v1/work-orders/{id}/transitions
POST            /api/v1/work-orders/{id}/parts         {partId, qty, action: RESERVE|ISSUE|RELEASE}
GET/POST        /api/v1/pm-plans ; GET /api/v1/pm-plans/{id}/preview?from&to
GET/POST        /api/v1/parts ; GET /api/v1/parts/{id}/movements
POST            /api/v1/meters/{id}/readings
GET             /api/v1/reports/kpis?from&to           (MTTR, MTBF, cumplimiento PM, backlog)
```
Errores con Problem Details (RFC 9457). Contrato en `openapi.yaml` versionado; el frontend genera su cliente tipado de ahí.

### Pruebas
- Dominio: pruebas unitarias de la máquina de estados + pruebas basadas en propiedades (jqwik): "ninguna secuencia de comandos válidos deja stock negativo", "toda orden cerrada tiene `completed_at`".
- Integración con Testcontainers (PostgreSQL real, nunca H2).
- Concurrencia: dos hilos reservando la última pieza → exactamente uno gana.
- `ApplicationModules.verify()` + documentación generada de módulos.

### CI mínima
GitHub Actions: build, pruebas, Spotless, Error Prone + NullAway (encaja con JSpecify de Spring 7), JaCoCo. Frontend: typecheck, lint, Vitest.

### Criterios de salida (medibles)
- 100 % de transiciones inválidas rechazadas con 409 y Problem Details (prueba parametrizada).
- Prueba de concurrencia de inventario verde 1 000 corridas seguidas.
- Generación de preventivos idempotente: correr el job 2 veces produce 0 duplicados.
- Cobertura de líneas en `workorders`, `inventory`, `preventive` ≥ 80 % (no en todo el repo).

**Lo que demuestra.** Modelado de dominio, consistencia transaccional, pruebas que importan.
**Viñeta (EN).** *Designed the domain core of a maintenance platform (work-order state machine, preventive scheduling by calendar and meter, ledger-based spare-parts inventory) as a Spring Modulith modular monolith, with property-based and Testcontainers tests guarding stock and state invariants.*

**Preguntas que te prepara.**
- ¿Por qué monolito modular y no microservicios? ¿Cuándo partirías un módulo?
- ¿Cómo evitas stock negativo con dos técnicos a la vez? ¿Bloqueo optimista o pesimista, y por qué ahí?
- ¿Por qué un libro de movimientos y no una columna `qty`?
- ¿Por qué transiciones como comandos y no `PATCH status`?
- ¿Por qué no H2 para pruebas?

---

## F2 · Multi-tenant, identidad y autorización (2 semanas) — mid

**Meta.** Que ningún tenant pueda ver ni escribir datos de otro, y poder demostrarlo con pruebas, no con promesas.

### ADRs
- **ADR-006 Modelo de tenencia: esquema compartido con `tenant_id` + Row-Level Security.** Alternativas: esquema por tenant, BD por tenant. *Por qué:* costo y operación lineales hasta cientos de tenants; migraciones una sola vez. *Costo:* vecino ruidoso y un bug de RLS es una fuga total. Se documenta la ruta a "silo" para un cliente grande (F6).
- **ADR-007 Doble barrera.** (1) Hibernate `@TenantId` filtra en la aplicación; (2) RLS en PostgreSQL con `FORCE ROW LEVEL SECURITY`, políticas `USING` y `WITH CHECK`, rol de aplicación que **no** es dueño de las tablas (el dueño se salta RLS). El tenant se fija por transacción con `set_config('app.tenant_id', ?, true)` (equivale a `SET LOCAL`: muere con la transacción y no se fuga a la siguiente petición del pool). Sin tenant fijado, `current_setting` es NULL y la política niega todo.
- **ADR-008 Identidad: Keycloak 26 con Organizations.** Un realm, una *organization* por tenant, mapper que mete el id de la organización en el token. *Alternativas:* Cognito (más barato y administrado), Auth0/Clerk (rápido, caro al crecer). *Por qué Keycloak:* las plantas piden on-prem o SSO con su AD; Keycloak es portable y estándar en industria. *Costo:* operarlo (un contenedor más, ~USD 30/mes, upgrades).
- **ADR-009 BFF, no tokens en el navegador.** Spring Security `oauth2Login` en el backend; el SPA recibe cookie de sesión `HttpOnly; Secure; SameSite=Lax`, CSRF con token. *Por qué:* la guía actual de OAuth para apps de navegador recomienda no exponer tokens a JavaScript. *Costo:* sesión en servidor (Spring Session en PostgreSQL) y CSRF.
- **ADR-010 El tenant sale del token, nunca del cuerpo ni de la URL.** Los campos `tenant_id` y `role` no son escribibles por ninguna API de usuario. (Es el bug clásico: RLS impecable, pero el usuario podía cambiarse de organización.)

### Autorización
Roles: `ADMIN`, `PLANNER`, `TECHNICIAN`, `REQUESTER`, `VIEWER`. Reglas de rol con `@PreAuthorize`; reglas de dominio en el servicio (un técnico solo mueve órdenes asignadas a él; un solicitante solo ve las suyas). Matriz rol × endpoint en un CSV que alimenta una prueba parametrizada.

### Tablas nuevas
`users(id=sub, tenant_id, display_name, role)` (proyección de Keycloak), `audit_log(id, tenant_id, actor, action, entity, entity_id, at, diff jsonb)` append-only, `spring_session*`.

### Pruebas
- **Suite de fuga entre tenants:** por cada endpoint, crear el recurso en A y pedirlo como B → 404 (no 403: no confirmes que existe). Escritura cruzada → 404 y 0 filas cambiadas.
- **Prueba de RLS directa:** conectar como el rol de aplicación sin tenant → 0 filas en todas las tablas con `tenant_id`. Una prueba que recorre `information_schema` y falla si alguna tabla con `tenant_id` no tiene RLS forzado.
- **Jobs sin sesión** (preventivos, reportes): fijan el tenant explícitamente por iteración; prueba que verifica que un job de A no toca B.
- Keycloak en Testcontainers para el flujo de login real.

### Criterios de salida
- 0 fugas en la suite (que corre en cada PR).
- Prueba de cobertura de RLS: 100 % de tablas con `tenant_id`.
- Matriz de permisos: 100 % de combinaciones probadas.

**Lo que demuestra.** Que entiendes aislamiento de datos en SaaS a nivel de base de datos, que es lo que distingue mid de junior en entrevistas de backend de producto.
**Viñeta (EN).** *Built tenant isolation in two layers (Hibernate tenant discriminator plus forced PostgreSQL row-level security under a non-owner role), with OIDC via Keycloak Organizations behind a BFF; a cross-tenant leak suite of [X] cases runs on every PR.*

**Preguntas.**
- ¿Por qué RLS si ya filtras en la aplicación? ¿Qué pasa con el pool de conexiones y `SET`?
- Esquema compartido vs. esquema por tenant vs. BD por tenant: ¿cuándo cambiarías?
- ¿Dónde guardas los tokens en un SPA y por qué no en `localStorage`?
- ¿404 o 403 para un recurso de otro tenant?
- ¿Cómo corren los jobs en segundo plano con RLS?

---

## F3 · Producción v0.1 (2.5 semanas) — mid+ / SDE II

**Meta.** URL pública, despliegue repetible, rollback probado, costo medido. Sin esto, todo lo anterior es un tutorial.

### ADRs
- **ADR-011 Cómputo: ECS Fargate (servicio estándar o Express Mode), no EKS ni Lambda ni App Runner.** App Runner dejó de aceptar clientes nuevos el 30 de abril de 2026 y AWS recomienda ECS Express Mode. EKS cuesta ~USD 73/mes solo el plano de control y no aporta con 2 servicios. Lambda castiga a Spring (arranque en frío) y a las sesiones. *Costo:* menos "K8s" en el CV; se compensa con F6 o N1.
- **ADR-012 Región.** `us-east-1` por precio, o `mx-central-1` (Querétaro) si el piloto pide datos en México y menor latencia. Decide con el piloto; Terraform parametriza la región.
- **ADR-013 Sin NAT Gateway.** ~USD 32/mes fijos. Tareas en subred pública con IP pública y grupo de seguridad que solo acepta del ALB, o endpoints de VPC para ECR/S3/Secrets Manager. Documenta el trade-off de superficie de ataque.
- **ADR-014 Migraciones expand/contract.** Flyway corre como tarea ECS de una sola vez antes del despliegue; ninguna migración rompe la versión N-1 del código (columnas nuevas nulas, renombres en dos despliegues).
- **ADR-015 Observabilidad neutral:** OpenTelemetry (agente Java o soporte OTel de Micrometer en Boot 4) → OTLP → Grafana Cloud (capa gratuita) o CloudWatch. Cambiar de proveedor es cambiar un endpoint.

### Infra (Terraform, módulos propios)
`network` (VPC, 2 AZ), `ecr`, `rds` (PostgreSQL 17, db.t4g.micro, cifrado KMS, PITR 7 días), `ecs` (cluster, servicio `api` x2 tareas ARM/Graviton, servicio `keycloak` x1), `alb` (HTTPS con ACM, redirección 80→443), `dns` (Route 53), `s3` (adjuntos, bloqueo público, URLs prefirmadas con prefijo por tenant, límite de tamaño y tipo), `secrets` (Secrets Manager inyectado en la definición de tarea), `budgets`, `iam` (rol por tarea, mínimo privilegio). Estado en S3 con bloqueo nativo de S3 (ya no necesitas DynamoDB para el lock).
Costo estimado: 2 tareas API ~USD 30, Keycloak ~USD 25, RDS ~USD 15, ALB ~USD 18, IPs públicas y extras ~USD 10 → **~USD 100/mes. Mide la factura real al día 30 y publícala.** Para bajar: Fargate Spot en no-prod, Keycloak en tarea chica, apagar staging fuera de horas.

### CI/CD
- PR: build y pruebas (incluye suite de fuga), `oasdiff` falla si el OpenAPI tiene cambios incompatibles, CodeQL, dependency review, `terraform fmt/validate`, `tflint`, `checkov`, `terraform plan` comentado en el PR.
- `main`: imagen con tag = SHA, escaneo con Trivy (falla en CRITICAL), SBOM con Syft, push a ECR, migración, despliegue con circuit breaker de ECS (rollback automático si no pasan health checks).
- Autenticación GitHub → AWS por OIDC; cero llaves de larga vida.
- Ambientes: `prod` permanente; `staging` con los mismos módulos, levantado bajo demanda.

### Producto
Tenant demo con datos sembrados que se reinicia cada noche (planta de inyección ficticia: 3 líneas, 40 activos, 6 meses de órdenes). Login demo de solo lectura en el README.

### Criterios de salida
- `git push` → producción en < 15 min, sin pasos manuales.
- Rollback ejercitado: desplegar una imagen rota a propósito y ver el circuit breaker regresar (captura en el repo).
- Restauración de RDS a un punto en el tiempo ensayada; tiempo medido.
- Factura del primer mes publicada.

**Lo que demuestra.** Que puedes ser dueño de un servicio en la nube de punta a punta: IaC, entrega continua segura, costo.
**Viñeta (EN).** *Shipped the platform to AWS (ECS Fargate, RDS PostgreSQL, ALB) with Terraform and keyless GitHub Actions deploys via OIDC; push-to-production in [X] min with automatic rollback, image scanning and SBOMs, at ~USD [X]/month.*

**Preguntas.**
- ¿Por qué ECS y no EKS? ¿Y por qué no Lambda?
- ¿Cómo migras el esquema sin downtime? ¿Cómo haces rollback de una migración?
- ¿Cómo entra el pipeline a AWS sin llaves?
- ¿Qué cuesta tu infra y qué quitarías primero?
- ¿Qué pasa si la tarea muere a mitad de una petición?

---

## F4 · Confiabilidad medida (2 semanas) — SDE II fuerte

**Meta.** Pasar de "está arriba" a "sé cuánto está arriba, cuánto aguanta y qué hago cuando se cae".

### SLOs (ventana de 28 días, publicados en el README)
- Disponibilidad: 99.5 % de peticiones `/api` sin 5xx (presupuesto de error ≈ 3.4 h equivalentes).
- Latencia: 95 % de GET < 300 ms y 95 % de POST < 500 ms, medidas en el ALB.
- Frescura de preventivos: 99 % de órdenes preventivas creadas antes de su `lead_days`.
Alertas por tasa de consumo del presupuesto en dos ventanas (rápida 1 h/5 min, lenta 6 h/30 min), al estilo del SRE Workbook; nada de alertar por CPU.

### Prueba de carga (k6)
Escenario realista: 100 tenants, 500 técnicos concurrentes, mezcla 70 % lectura / 30 % escritura, picos de cambio de turno. Encontrar el punto de quiebre, explicar el cuello (sospechosos: N+1 en listados, pool de Hikari, índices compuestos `(tenant_id, status, due_at)`, serialización), arreglar, volver a correr. Publicar antes/después con gráficas. Smoke de k6 nocturno en CI contra staging.

### Patrones nuevos
- **Outbox transaccional** para eventos de dominio (`WorkOrderCreated`, `WorkOrderCompleted`, `PartBelowReorderPoint`): registro de publicación de eventos de Spring Modulith en la misma transacción, externalizado a SNS → SQS. Entrega al menos una vez; los consumidores (G2) son idempotentes por `event_id`. Es el puente con G2.
- **Idempotency-Key** en `POST /work-orders` y en transiciones (tabla `idempotency_keys(tenant_id, key, request_hash, response, expires_at)`); necesario para el modo sin conexión de F5.
- **Límites por tenant** (token bucket con Bucket4j) y `429` con `Retry-After`.
- **ShedLock** para que el generador de preventivos corra una vez aunque haya 2 tareas.

### Game day
Tres fallas inyectadas en staging: matar tareas en carga, agotar conexiones de la BD, revocar un secreto. Por cada una: detección (qué alerta sonó y cuándo), mitigación, runbook en `docs/runbooks/` y postmortem sin culpables. Es *simulado*; el runbook de un incidente real llega en F5.

### Criterios de salida
- SLO y presupuesto de error visibles en un dashboard público (captura o enlace de solo lectura).
- Reporte de k6 con mejora medida en p95 o throughput, y la causa explicada.
- 3 runbooks + 1 postmortem.
- Prueba de outbox: matar el proceso entre el commit y la publicación → el evento sale al reiniciar, 0 perdidos en 1 000 intentos.

**Lo que demuestra.** Pensamiento SRE de producto: objetivos de servicio, capacidad, mensajería confiable.
**Viñeta (EN).** *Defined SLOs (99.5% availability, p95 < 300 ms) with multi-window burn-rate alerts; k6 load tests located a [cuello] bottleneck and raised throughput [X]× at p95 [X] ms; transactional outbox delivers domain events with zero loss under crash tests.*

**Preguntas.**
- ¿Cómo escogiste 99.5 % y no 99.9 %? ¿Qué haces cuando se acaba el presupuesto de error?
- Explícame tu outbox. ¿Exactly-once existe?
- Tu prueba de carga encontró X. ¿Cómo lo diagnosticaste?
- ¿Por qué alertas por tasa de consumo y no por umbral?
- ¿Qué pasa si dos tareas corren el job de preventivos a la vez?

---

## F5 · Piloto con planta real (12 semanas calendario, ~4 h/semana) — senior en operación

**Meta.** Usuarios reales, datos reales, un incidente real atendido con runbook. Es lo único del plan que no se puede fingir.

### Alcance
- **Onboarding:** importación CSV de activos y refacciones con validación y reporte de errores por fila; etiquetas QR por activo (escanear abre el activo y "reportar falla").
- **PWA para técnicos:** captura de cierre sin conexión (cola local + Idempotency-Key al reconectar). Limita el alcance offline a cerrar órdenes y registrar lecturas.
- **Notificaciones:** correo (SES) al asignar y al vencer; WhatsApp solo por la API oficial (Cloud API), nunca librerías no oficiales.
- **Exportación completa de datos del tenant** (requisito del acuerdo de piloto: los datos son suyos).
- **Respaldos y restauración:** RPO y RTO definidos y medidos en un simulacro con datos del piloto.

### Legal y acuerdo (una hoja)
Datos del cliente son suyos, exportables cuando quieran; sin garantía; qué pasa al terminar (entrega o cierre con 30 días de aviso); aviso de privacidad conforme a la LFPDPPP vigente porque habrá nombres de técnicos; permiso para caso de estudio, anónimo si lo piden. Limita el piloto a una línea o un área.

### Métricas de producto
Usuarios activos por semana, órdenes reales registradas, % de órdenes cerradas con código de falla, cumplimiento de preventivos antes/después, MTTR de la línea piloto. Si al día 90 quieren seguir, propón una cuota baja.

### Criterios de salida
- ≥ 8 semanas de uso semanal real en al menos una línea.
- ≥ 1 incidente real con detección, mitigación, runbook actualizado y postmortem.
- Simulacro de restauración con RPO/RTO medidos.
- Caso de estudio publicado (aunque sea anónimo).

**Lo que demuestra.** Ownership de verdad: soporte, priorización con un usuario que no eres tú, decisiones bajo restricciones.
**Viñetas (EN).**
- *Ran a 90-day pilot with a manufacturing plant: [X] weekly active technicians, [X] real work orders, preventive compliance from [X]% to [X]%.*
- *Owned on-call for the pilot; resolved a production incident ([tipo]) in [X] min using a written runbook and published a blameless postmortem.*
- (si aplica) *Converted the pilot into a paying customer.*

**Preguntas.**
- Cuéntame de un incidente en producción. ¿Qué cambiaste después?
- ¿Qué pidió el usuario que decidiste no construir y por qué?
- ¿Cómo manejas datos personales de los técnicos?
- ¿Cómo diseñaste el modo sin conexión y qué conflictos resolviste?

---

## F6 · Producto senior (3 semanas) — senior+

**Meta.** Las decisiones que toma alguien que piensa en 100 clientes, no en uno.

### Alcance
- **Modelo de amenazas STRIDE** del sistema completo (G1+G2) y checklist OWASP ASVS nivel 2 con estado por control; escaneo DAST con ZAP contra staging en CI nocturno.
- **Tiers de aislamiento (pool / bridge / silo):** enrutamiento por tenant a una BD dedicada para un cliente "enterprise" (`AbstractRoutingDataSource` + registro de tenants), con la misma suite de fuga corriendo en ambos modos. Documenta cuándo conviene cada uno.
- **Metering y cuotas por tenant:** órdenes, almacenamiento, llamadas a la IA (viene de G2). Costo unitario por tenant estimado con datos de facturación.
- **Versionado de API** con el soporte nativo de Spring Framework 7 y política de deprecación (`Deprecation` y `Sunset`), `oasdiff` como guardián.
- **Feature flags** con OpenFeature para liberar por tenant.
- **Pruebas de contrato con G2** (el OpenAPI de G1 y el esquema de eventos son contratos; ver integración).
- **Eliminación de tenant** con borrado verificable (BD, S3, índices de G2) y registro de cumplimiento.
- **Artículo técnico** de 1 500–2 000 palabras: "Multi-tenancy con RLS en Spring Boot 4: lo que se rompe" o el postmortem del piloto.

### Criterios de salida
- Threat model y ASVS publicados en `docs/security/`.
- Suite de fuga verde en modo pool y silo.
- Dashboard de costo por tenant.
- Artículo publicado.

**Lo que demuestra.** Criterio de arquitectura y de negocio: seguridad sistemática, evolución de API, economía unitaria.
**Viñeta (EN).** *Added pool and silo tenancy tiers behind the same isolation test suite, per-tenant metering and quotas, versioned APIs with deprecation policy, and an OWASP ASVS L2-mapped threat model.*

**Preguntas.**
- ¿Cómo escalarías a 1 000 tenants? ¿Y qué haces con un tenant ruidoso?
- ¿Cuándo mueves a un cliente a silo? ¿Qué cuesta?
- ¿Cómo depreca una API sin romper a los clientes?
- ¿Qué cambiarías si empezaras de nuevo?

---

## Integración con G2 (resumen; el detalle está en el plan de G2)

- G1 es dueño de la verdad (activos, órdenes, refacciones). G2 nunca escribe en tablas de G1.
- Eventos de G1 → SNS → SQS de G2, en formato CloudEvents con `id`, `tenantid`, `type`, `dataschema` versionado.
- G2 → G1 solo por `POST /api/v1/work-orders/{id}/suggestions` con cuenta de servicio (client credentials de Keycloak, scope `suggestions:write`, claim de tenant). La sugerencia queda `PENDING`; un humano la acepta o rechaza en la UI.
- Tabla nueva en G1: `suggestions(id, tenant_id, work_order_id, source, model_version, payload jsonb, status, decided_by, decided_at)`.
- Si G2 se cae, G1 no se entera: las sugerencias llegan tarde. Son SLOs separados.

---

## Estrategia de pruebas (consolidada)

| Capa | Herramienta | Cuándo corre |
|---|---|---|
| Dominio + propiedades | JUnit 5, jqwik | Cada PR |
| Límites de módulos | Spring Modulith `verify()` | Cada PR |
| Integración | Testcontainers (PostgreSQL, Keycloak, LocalStack para SNS/SQS/S3) | Cada PR |
| Aislamiento | Suite de fuga + cobertura de RLS | Cada PR |
| Contrato | `oasdiff`; esquemas de eventos con JSON Schema | Cada PR |
| E2E | Playwright, 3 flujos: reportar falla, cerrar orden con refacción, preventivo generado | `main` |
| Rendimiento | k6 smoke nocturno; carga completa antes de cada release mayor | Nocturno |
| Seguridad | CodeQL, Trivy, checkov, ZAP | PR / nocturno |
| Mutación (opcional) | PIT en `inventory` y `workorders` | Semanal |

---

## Riesgos y mitigaciones

| Riesgo | Probabilidad | Mitigación |
|---|---|---|
| Se queda en CRUD bonito sin producción | Alta | F3 es innegociable antes de publicar el repo |
| Costo de AWS mientras buscas trabajo | Media | Budgets a USD 80, sin NAT, Graviton, staging bajo demanda; ruta B: Cognito en lugar de Keycloak |
| No consigues planta para el piloto | Media | F0–F4 y F6 no dependen del piloto; el game day cubre el runbook, marcado como simulado |
| Código hecho por agente que no puedes defender | Alta | Dominio, tenencia y ADRs a mano; antes de cada fase, explica en voz alta un módulo al azar |
| Alcance de F5 (offline, notificaciones) se come el tiempo | Alta | Offline solo para cerrar órdenes y lecturas; nada más |
| Boot 4 / Jackson 3 con librerías que aún no migran | Media | Fija versiones; documenta cada incompatibilidad (es material de entrevista) |
| Fuga entre tenants en producción | Baja, impacto total | Doble barrera + suite en cada PR + rol no dueño + prueba de cobertura de RLS |

---

## Lo que deliberadamente no está

Kubernetes (no se justifica con 2 servicios; va en N1 o en un proyecto de plataforma), microservicios, GraphQL, multi-región, event sourcing completo (el libro de inventario y `work_order_events` dan la auditoría que importa sin el costo), Kafka (vive en N3), cualquier cosa de Odoo o fintech.

---

## Fuentes revisadas (últimos 6 meses donde aplica)
- Spring Boot 4: notas de versión y guía de migración para equipos en producción — https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Release-Notes · https://dev.to/aytronn/spring-boot-40-migration-guide-for-production-teams-what-actually-breaks-and-how-to-upgrade-safely-22me
- RLS multi-tenant, el bug que pasó a pesar de RLS (sep 2026) — https://www.indiehackers.com/post/postgres-row-level-security-for-a-multi-tenant-saas-what-i-set-up-and-the-bug-that-slipped-past-it-anyway-be5ce43b78
- Keycloak Organizations con permisos finos (may 2026) — https://www.keycloak.org/2026/05/org-fgap · multitenancy en Spring Security 7.2 — https://docs.spring.io/spring-security/reference/7.2/servlet/oauth2/resource-server/multitenancy.html
- Fin de App Runner y ECS Express Mode (abr–nov 2026) — https://encore.dev/articles/end-of-app-runner · https://encore.dev/articles/app-runner-alternatives
