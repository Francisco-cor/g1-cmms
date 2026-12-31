package com.g1.cmms;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Always tests against real PostgreSQL 17 (never H2).
 * Flyway runs as DDL owner (g1_owner); runtime queries execute under the non-owner NOBYPASSRLS role (g1_app)
 * so PostgreSQL actively enforces FORCE ROW LEVEL SECURITY on every test!
 */
public abstract class PostgresTestBase {

    public static final UUID TENANT_A = UUID.fromString("00000000-0000-0000-0000-000000000001");
    public static final UUID TENANT_B = UUID.fromString("00000000-0000-0000-0000-000000000002");

    private static final boolean DOCKER_AVAILABLE = isDockerAvailable();
    private static volatile PostgreSQLContainer pgContainer;

    private static boolean isDockerAvailable() {
        if (System.getenv("G1_TEST_DB_URL") != null) {
            return false;
        }
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable ex) {
            return false;
        }
    }

    private static synchronized PostgreSQLContainer getContainer() {
        if (pgContainer == null) {
            pgContainer = new PostgreSQLContainer("postgres:17-alpine")
                    .withDatabaseName("g1_test")
                    .withUsername("g1_owner")
                    .withPassword("g1_owner_pass");
            pgContainer.start();
        }
        return pgContainer;
    }

    protected static String resolvedJdbcUrl() {
        if (DOCKER_AVAILABLE) {
            return getContainer().getJdbcUrl();
        }
        return System.getenv().getOrDefault("G1_TEST_DB_URL", "jdbc:postgresql://localhost:5439/g1_test");
    }

    protected static String ownerUser() {
        return DOCKER_AVAILABLE
                ? getContainer().getUsername()
                : System.getenv().getOrDefault("G1_TEST_DB_USER", "g1_owner");
    }

    protected static String ownerPassword() {
        return DOCKER_AVAILABLE
                ? getContainer().getPassword()
                : System.getenv().getOrDefault("G1_TEST_DB_PASSWORD", "g1_owner_pass");
    }

    protected static Connection openOwnerConnection() throws SQLException {
        return DriverManager.getConnection(resolvedJdbcUrl(), ownerUser(), ownerPassword());
    }

    protected static Connection openAppConnection() throws SQLException {
        return DriverManager.getConnection(resolvedJdbcUrl(), "g1_app", "g1_app_pass");
    }

    protected static void truncateDomainTablesAndSeedTenants() {
        try (Connection c = openOwnerConnection();
                var st = c.createStatement()) {
            st.execute("""
                    TRUNCATE TABLE suggestions, work_order_attachments, pm_occurrences, pm_plans,
                                   stock_movements, stock_levels, stock_locations, parts,
                                   work_order_tasks, work_order_events, work_orders,
                                   meter_readings, meters, assets, asset_models, sites,
                                   failure_taxonomy, counters, audit_log, users,
                                   tenant_feature_flags, tenant_quotas, tenant_usage_events,
                                   idempotency_keys RESTART IDENTITY CASCADE
                    """);
            st.execute("""
                    INSERT INTO tenants (id, slug, name, plan)
                    VALUES ('00000000-0000-0000-0000-000000000001', 'default', 'Plant Alpha', 'STANDARD')
                    ON CONFLICT (id) DO NOTHING
                    """);
            st.execute("""
                    INSERT INTO tenants (id, slug, name, plan)
                    VALUES ('00000000-0000-0000-0000-000000000002', 'plant-beta', 'Plant Beta', 'STANDARD')
                    ON CONFLICT (id) DO NOTHING
                    """);
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed to reset test DB", ex);
        }
    }

    @DynamicPropertySource
    static void registerPgProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestBase::resolvedJdbcUrl);
        registry.add("spring.datasource.username", () -> "g1_app");
        registry.add("spring.datasource.password", () -> "g1_app_pass");
        registry.add("spring.flyway.user", PostgresTestBase::ownerUser);
        registry.add("spring.flyway.password", PostgresTestBase::ownerPassword);
    }
}
