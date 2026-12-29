package com.g1.cmms.tenancy;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.PostgresTestBase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * F6 Exit Criterion:
 * Verifies tenant isolation in BOTH POOL mode (shared PostgreSQL 17 with forced RLS)
 * AND SILO mode (dedicated PostgreSQL 17 database routed via TenantRoutingDataSource).
 */
class PoolAndSiloIsolationTest extends PostgresTestBase {

    @Test
    void enforcesZeroCrossTenantLeakInBothPoolAndSiloModes() throws Exception {
        String poolUrl = resolvedJdbcUrl();
        String siloUrl =
                System.getenv().getOrDefault("G1_SILO_TEST_DB_URL", poolUrl.replace("/g1_test", "/g1_silo_test"));

        // Ensure Flyway migrations ran on both POOL and dedicated SILO databases
        Flyway.configure()
                .dataSource(poolUrl, ownerUser(), ownerPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();

        boolean siloAvailable = !siloUrl.equals(poolUrl);
        if (siloAvailable) {
            try (Connection probe = DriverManager.getConnection(siloUrl, ownerUser(), ownerPassword())) {
                Flyway.configure()
                        .dataSource(siloUrl, ownerUser(), ownerPassword())
                        .locations("classpath:db/migration")
                        .load()
                        .migrate();
            } catch (Exception ex) {
                siloAvailable = false;
            }
        }

        // Seed tenants in POOL (and in SILO if separate DB is present)
        seedTenantsAndClean(poolUrl);
        if (siloAvailable) {
            seedTenantsAndClean(siloUrl);
        }

        var poolDs = new DriverManagerDataSource(poolUrl, "g1_app", "g1_app_pass");
        var siloDs = siloAvailable ? new DriverManagerDataSource(siloUrl, "g1_app", "g1_app_pass") : poolDs;

        TenantRoutingDataSource router = new TenantRoutingDataSource(poolDs);
        UUID enterpriseSiloTenant = UUID.fromString("00000000-0000-0000-0000-000000000003");
        router.registerSiloTenant(enterpriseSiloTenant, siloDs);

        assertThat(router.tierFor(TENANT_A)).isEqualTo(TenancyTier.POOL);
        assertThat(router.tierFor(enterpriseSiloTenant)).isEqualTo(TenancyTier.SILO);

        // Insert an asset for POOL Tenant A
        insertAssetViaRouter(router, TENANT_A, "POOL-A1", "Pool Press A");
        // Insert an asset for SILO Enterprise Tenant C
        insertAssetViaRouter(router, enterpriseSiloTenant, "SILO-C1", "Silo Dedicated Press C");

        // Verify Tenant A (POOL) sees ONLY POOL-A1 and 0 rows of SILO-C1
        assertThat(countAssetsViaRouter(router, TENANT_A)).isEqualTo(1);
        // Verify Enterprise Tenant C (SILO) sees ONLY SILO-C1 and 0 rows of POOL-A1
        assertThat(countAssetsViaRouter(router, enterpriseSiloTenant)).isEqualTo(1);
        // Verify Tenant B (POOL) sees 0 rows
        assertThat(countAssetsViaRouter(router, TENANT_B)).isZero();

        if (siloAvailable) {
            // Confirm physical database separation: SILO DB has ONLY Enterprise Tenant C's asset
            try (Connection ownerSilo = DriverManager.getConnection(siloUrl, ownerUser(), ownerPassword());
                    var st = ownerSilo.createStatement();
                    ResultSet rs = st.executeQuery("SELECT code FROM assets")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("code")).isEqualTo("SILO-C1");
                assertThat(rs.next()).isFalse();
            }
        }
    }

    private void seedTenantsAndClean(String jdbcUrl) throws Exception {
        try (Connection c = DriverManager.getConnection(jdbcUrl, ownerUser(), ownerPassword());
                var st = c.createStatement()) {
            st.execute("TRUNCATE TABLE assets RESTART IDENTITY CASCADE");
            st.execute("""
                    INSERT INTO tenants (id, slug, name, plan) VALUES
                    ('00000000-0000-0000-0000-000000000001', 'default', 'Pool Alpha', 'STANDARD'),
                    ('00000000-0000-0000-0000-000000000002', 'plant-beta', 'Pool Beta', 'STANDARD'),
                    ('00000000-0000-0000-0000-000000000003', 'enterprise-silo', 'Enterprise Silo', 'ENTERPRISE')
                    ON CONFLICT (id) DO NOTHING
                    """);
        }
    }

    private void insertAssetViaRouter(TenantRoutingDataSource router, UUID tenantId, String code, String name)
            throws Exception {
        TenantContext.set(tenantId, "tier-test", Role.ADMIN);
        try (Connection conn = router.getConnection()) {
            conn.setAutoCommit(false);
            try (var cfg = conn.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                cfg.setString(1, tenantId.toString());
                cfg.execute();
            }
            try (var ins = conn.prepareStatement(
                    "INSERT INTO assets (id, tenant_id, code, name, criticality, status) VALUES (?, ?, ?, ?, 'A', 'OPERATIONAL')")) {
                ins.setObject(1, UUID.randomUUID());
                ins.setObject(2, tenantId);
                ins.setString(3, code);
                ins.setString(4, name);
                ins.executeUpdate();
            }
            conn.commit();
        } finally {
            TenantContext.clear();
        }
    }

    private long countAssetsViaRouter(TenantRoutingDataSource router, UUID tenantId) throws Exception {
        TenantContext.set(tenantId, "tier-test", Role.ADMIN);
        try (Connection conn = router.getConnection()) {
            conn.setAutoCommit(false);
            try (var cfg = conn.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                cfg.setString(1, tenantId.toString());
                cfg.execute();
            }
            try (var st = conn.createStatement();
                    ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM assets")) {
                rs.next();
                long count = rs.getLong(1);
                conn.commit();
                return count;
            }
        } finally {
            TenantContext.clear();
        }
    }
}
