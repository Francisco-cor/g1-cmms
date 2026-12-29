package com.g1.cmms.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.assets.internal.AssetService;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * F2 Exit Criteria:
 * 1. 100% of tables containing a tenant_id column MUST have ENABLE + FORCE ROW LEVEL SECURITY.
 * 2. Connecting as the non-owner role g1_app without app.tenant_id returns 0 rows on every tenant table.
 * 3. Attempting to INSERT a row for Tenant A while app.tenant_id is Tenant B fails RLS WITH CHECK.
 */
@SpringBootTest
class RlsCoverageAndEnforcementTest extends PostgresTestBase {

    @Autowired
    AssetService assetService;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void everyTableWithTenantIdHasForcedRowLevelSecurity() throws SQLException {
        List<String> tenantTables = new ArrayList<>();
        try (Connection c = openOwnerConnection();
                var st = c.createStatement();
                ResultSet rs = st.executeQuery("""
                        SELECT DISTINCT col.table_name, cls.relrowsecurity, cls.relforcerowsecurity
                        FROM information_schema.columns col
                        JOIN pg_class cls ON cls.relname = col.table_name
                        JOIN pg_namespace ns ON ns.oid = cls.relnamespace AND ns.nspname = col.table_schema
                        WHERE col.table_schema = 'public'
                          AND col.column_name = 'tenant_id'
                        ORDER BY col.table_name
                        """)) {
            while (rs.next()) {
                String table = rs.getString("table_name");
                boolean rlsEnabled = rs.getBoolean("relrowsecurity");
                boolean rlsForced = rs.getBoolean("relforcerowsecurity");
                tenantTables.add(table);
                assertThat(rlsEnabled).as("Table %s must ENABLE RLS", table).isTrue();
                assertThat(rlsForced).as("Table %s must FORCE RLS", table).isTrue();
            }
        }
        assertThat(tenantTables)
                .contains(
                        "assets",
                        "work_orders",
                        "work_order_events",
                        "pm_plans",
                        "pm_occurrences",
                        "parts",
                        "stock_levels",
                        "stock_movements",
                        "users",
                        "audit_log");
    }

    @Test
    void appRoleWithoutTenantSeesZeroRowsAndCannotCrossWrite() throws SQLException {
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        try {
            assetService.createAsset(
                    TENANT_A,
                    new AssetService.CreateAssetCommand(null, null, null, "RLS-A1", "Press A1", null, "A", null));
        } finally {
            TenantContext.clear();
        }

        // Direct connection as g1_app WITHOUT setting app.tenant_id -> MUST return 0 rows on ALL tenant tables
        try (Connection appConn = openAppConnection();
                var st = appConn.createStatement()) {
            List<String> tables = new ArrayList<>();
            try (ResultSet rs = st.executeQuery("""
                    SELECT DISTINCT table_name
                    FROM information_schema.columns
                    WHERE table_schema = 'public' AND column_name = 'tenant_id'
                    """)) {
                while (rs.next()) {
                    tables.add(rs.getString(1));
                }
            }
            for (String table : tables) {
                try (ResultSet cnt = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
                    cnt.next();
                    assertThat(cnt.getLong(1))
                            .as("g1_app without app.tenant_id must see 0 rows in %s", table)
                            .isZero();
                }
            }

            // Now bind Tenant B and verify WITH CHECK blocks inserting a Tenant A row
            appConn.setAutoCommit(false);
            try (var setCfg = appConn.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                setCfg.setString(1, TENANT_B.toString());
                setCfg.execute();
            }
            assertThatThrownBy(() -> {
                        try (var ins = appConn.prepareStatement(
                                "INSERT INTO sites (id, tenant_id, name) VALUES (?, ?, 'Cross-Tenant Hack')")) {
                            ins.setObject(1, UUID.randomUUID());
                            ins.setObject(2, TENANT_A);
                            ins.executeUpdate();
                        }
                    })
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("row-level security policy");
            appConn.rollback();
        }
    }
}
