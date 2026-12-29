# Multi-Tenancy con Row-Level Security en Spring Boot 4: Lo que realmente se rompe

*Lecciones de ingeniería extraídas directamente de implementar y verificar G1 CMMS sobre Java 25 LTS, Spring Boot 4.2, Spring Modulith 2.2 y PostgreSQL 17.*

---

## Introducción: por qué "pon `WHERE tenant_id = ?`" nunca es suficiente

Cuando diseñas tu primer SaaS B2B en un esquema compartido de PostgreSQL, la tentación natural es resolver el aislamiento en la capa de aplicación: agregar una columna `tenant_id`, pasar el identificador desde el controlador a cada servicio y confiar en que ninguna consulta olvidará el predicado. Durante las primeras semanas funciona. El problema aparece cuando el sistema crece hacia reportes agregados de KPIs (MTTR, MTBF), consultas recursivas de jerarquía de activos (`WITH RECURSIVE`), jobs en segundo plano que generan órdenes preventivas o endpoints de exportación masiva.

Basta **un solo `JOIN` o consulta nativa sin `WHERE tenant_id = :t`** para producir una fuga silenciosa entre plantas industriales. Por eso, en G1 adoptamos una arquitectura de **doble barrera** (ADR-007): filtrado explícito en la aplicación **más** Row-Level Security (RLS) forzado directamente en PostgreSQL 17.

En teoría, activar RLS parece cuestión de cinco líneas de SQL. En la práctica, combinar PostgreSQL 17, HikariCP, Flyway, Spring Security 7 y Spring Boot 4 expone **seis fallas reales** que no suelen aparecer en los tutoriales. Aquí documentamos exactamente qué se rompe y cómo lo resolvimos con pruebas verificables.

---

## Falla #1: Conectar la aplicación como dueño de las tablas silencia RLS por completo

El error más común en implementaciones de RLS ocurre el primer día: Flyway crea las tablas usando el usuario `postgres` o `g1_owner`, y la aplicación Spring Boot reutiliza exactamente esas mismas credenciales en `spring.datasource.username`.

En PostgreSQL, **el dueño de una tabla y cualquier superusuario se saltan las políticas de RLS por defecto**. Incluso si ejecutas `ALTER TABLE assets ENABLE ROW LEVEL SECURITY`, una consulta como `g1_owner` seguirá devolviendo filas de todos los tenants sin emitir ni una advertencia.

**Cómo lo resolvimos:**
1. Separamos estrictamente las identidades en `application.yml`: `spring.flyway.user` corre como `g1_owner` (solo durante despliegues en una tarea ECS de una sola vez, ADR-014), mientras que el runtime de la API usa `g1_app`, un rol creado explícitamente con `NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS`.
2. En `V003__f2_users_audit_sessions_and_rls.sql`, aplicamos tanto `ENABLE ROW LEVEL SECURITY` como **`FORCE ROW LEVEL SECURITY`** sobre cada tabla con `tenant_id`, con políticas que cubren tanto lecturas (`USING`) como escrituras (`WITH CHECK`):

```sql
CREATE OR REPLACE FUNCTION g1_current_tenant() RETURNS UUID
LANGUAGE SQL STABLE AS $$
    SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid;
$$;

CREATE POLICY tenant_isolation_assets ON assets
    USING (tenant_id = g1_current_tenant())
    WITH CHECK (tenant_id = g1_current_tenant());
```

3. Blindamos la regresión con una prueba automática (`RlsCoverageAndEnforcementTest`) que recorre `information_schema.columns` y `pg_class` en cada PR. Si alguien agrega una nueva tabla con `tenant_id` (como `outbox_events` en F4 o `suggestions` en F6) y olvida forzar RLS, el build falla inmediatamente.

---

## Falla #2: Fuga de sesión en HikariCP si usas `SET` en lugar de `set_config(..., true)`

Un pool de conexiones como HikariCP reutiliza la misma conexión TCP de PostgreSQL entre peticiones de distintos clientes. Si un filtro HTTP ejecuta `SET app.tenant_id = '<tenant-A>'` y la siguiente petición del tenant B llega a esa misma conexión (o entra un job de mantenimiento sin sesión), PostgreSQL conservará el valor de sesión del tenant A.

**Cómo lo resolvimos:**
Nunca usamos `SET` a nivel de sesión. En su lugar, ejecutamos `SELECT set_config('app.tenant_id', :tenantId, true)` **al inicio de cada transacción**. El tercer parámetro (`true`) equivale a `SET LOCAL`: PostgreSQL garantiza atómicamente que la variable muere en cuanto la transacción hace `COMMIT` o `ROLLBACK`, sin importar si la aplicación lanzó una excepción inesperada.

Además, cuando `app.tenant_id` no está fijado, `current_setting('app.tenant_id', true)` devuelve cadena vacía, `NULLIF` la convierte en `NULL`, y en SQL `tenant_id = NULL` evalúa a `UNKNOWN` (falso): **fallo cerrado por defecto** (0 filas leídas, 0 escrituras permitidas).

---

## Falla #3: El orden de proxies en Spring AOP y el golpe silencioso de la auto-invocación

Esta fue una falla real que nos golpeó implementando `DemoPlantSeeder` en F3.

Para inyectar `set_config('app.tenant_id', ?, true)` de forma transparente en cada servicio, creamos `TenantRlsAspect`, un aspecto `@Before` sobre `@Transactional`. Aquí hay dos trampas sutiles:

1. **Orden de ejecución:** Si el aspecto corre *antes* de que `TransactionInterceptor` abra la transacción, `set_config(..., true)` corre en modo autocommit y expira inmediatamente antes de la primera consulta SQL. La solución es fijar `@EnableTransactionManagement(order = 0)` en la clase principal y `@Order(10)` en `TenantRlsAspect`, garantizando que el aspecto siempre corre *dentro* de la transacción activa.
2. **Auto-invocación (`this::metodo`):** En `DemoPlantSeeder`, llamamos `jobRunner.runAsTenant(DEMO_TENANT_ID, ..., this::seedInsideTenantTransaction)` donde `seedInsideTenantTransaction()` llevaba `@Transactional`. Como la llamada era interna sobre `this`, el proxy de Spring jamás se invocó, el aspecto RLS no corrió, y PostgreSQL rechazó el `INSERT` con `PSQLException: new row violates row-level security policy`.

Fue una victoria de la arquitectura: **la base de datos atrapó un bug de Spring AOP antes de llegar a producción**. Reemplazamos la auto-invocación por `TransactionTemplate` explícito con `set_config` dentro del callback.

---

## Falla #4: `ON CONFLICT` vs. transacciones abortadas en PostgreSQL durante importaciones masivas

En F5 implementamos la importación CSV de activos y refacciones con reporte de errores por fila. En el primer intento, envolvimos el ciclo completo en `@Transactional` y capturamos `DataIntegrityViolationException` cuando una fila traía un código duplicado.

En MySQL u Oracle eso continúa; en PostgreSQL, **cualquier error de integridad (`23505 unique_violation`) marca la transacción entera como abortada** (`current transaction is aborted, commands ignored until end of transaction block`). Al terminar el método, las filas válidas también se perdían en el rollback.

La solución limpia en PostgreSQL 17 no es abrir N transacciones separadas (lento) ni abusar de savepoints por fila, sino delegar la deduplicación al motor con `INSERT ... ON CONFLICT (tenant_id, code) DO NOTHING` y comprobar si el conteo de filas afectadas fue `0` para registrar el error en el reporte de fila.

---

## Falla #5: RLS impecable, pero el usuario podía cambiar de tenant en el request

Uno de los bugs clásicos documentados en SaaS multi-tenant en 2026 ocurre cuando la capa de base de datos está blindada, pero un endpoint acepta `tenant_id` en un header (`X-Tenant-Id`) o en el JSON de entrada sin compararlo contra el token autenticado.

Por ADR-010, ningún DTO de entrada en G1 acepta `tenantId` ni `role`. `TenantPrincipalFilter` construye `TenantContext` únicamente desde `G1Principal` (sesión BFF autenticada vía Keycloak Organizations o JWT de cuenta de servicio `G2`), y `CrossTenantLeakTest` verifica en cada PR que toda lectura o escritura cruzada desde el Tenant B sobre recursos del Tenant A devuelva **`404 Not Found`** (nunca `403`, para no confirmar existencia) y mute exactamente **0 filas**.

---

## Falla #6: ¿Qué pasa cuando un cliente enterprise exige base de datos dedicada?

El esquema compartido con RLS es imbatible en economía unitaria hasta cientos de tenants (~USD 2.50/tenant amortizado en nuestro cálculo base de F6). Sin embargo, un cliente regulado o con tráfico extremo eventualmente pedirá aislamiento físico (**Silo**).

Si el aislamiento vive limpio detrás de `TenantContext`, dar el salto a multi-tier (Pool / Bridge / Silo) no requiere reescribir servicios. En F6 añadimos `TenantRoutingDataSource` (extendiendo `AbstractRoutingDataSource` de Spring), que resuelve el `DataSource` destino usando el mismo `TenantContext.currentTenantIdOrNull()`:

- Tenants estándar → `POOL` (esquema compartido + RLS forzado).
- Tenants enterprise registrados → `SILO_<uuid>` (base PostgreSQL 17 dedicada, manteniendo exactamente el mismo esquema Flyway y las mismas políticas RLS como segunda barrera).

Y lo más importante: ejecutamos la **misma suite de aislamiento** (`PoolAndSiloIsolationTest`) contra dos bases PostgreSQL 17 reales (`g1_test` y `g1_silo_test`) para demostrar cero fugas en ambos modos.

---

## Conclusión

Row-Level Security en PostgreSQL 17 con Spring Boot 4 funciona de maravilla en producción, pero solo si tratas el aislamiento como un **invariante probado en CI**, no como una suposición de diseño. Separa los roles de migración y runtime, amarra `set_config` al ciclo de vida transaccional, vigila la auto-invocación de proxies Spring, y exige en tu pipeline una prueba de cobertura de RLS del 100% junto a una suite de fuga entre tenants.
