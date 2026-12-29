package com.g1.cmms.demo;

import com.g1.cmms.tenancy.TenantJobRunner;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deterministic demo plant seeder (F3):
 * Fictitious injection molding plant with 3 production lines, 40 hierarchical assets,
 * spare parts, ISO 14224 taxonomy, PM plans, and 6 months of historical work orders.
 */
@Service
public class DemoPlantSeeder {

    public static final UUID DEMO_TENANT_ID = UUID.fromString("00000000-0000-0000-0000-000000000099");

    private final JdbcClient jdbc;
    private final TenantJobRunner jobRunner;
    private final TransactionTemplate tx;

    public DemoPlantSeeder(JdbcClient jdbc, TenantJobRunner jobRunner, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.jobRunner = jobRunner;
        this.tx = tx;
    }

    public record DemoSeedSummary(UUID tenantId, int lines, int assets, int workOrders, int parts, int pmPlans) {}

    public DemoSeedSummary seedDemoPlant() {
        ensureDemoTenant();
        return jobRunner.runAsTenant(DEMO_TENANT_ID, "demo-seeder", () -> {
            DemoSeedSummary summary = tx.execute(status -> {
                jdbc.sql("SELECT set_config('app.tenant_id', :tid, true)")
                        .param("tid", DEMO_TENANT_ID.toString())
                        .query(String.class)
                        .single();
                return seedInsideTenantTransaction();
            });
            if (summary == null) {
                throw new IllegalStateException("Demo seed transaction returned null");
            }
            return summary;
        });
    }

    private void ensureDemoTenant() {
        jdbc.sql("""
                        INSERT INTO tenants (id, slug, name, plan)
                        VALUES (:id, 'demo-injection-plant', 'Queretaro Injection Molding Demo Plant', 'STANDARD')
                        ON CONFLICT (id) DO NOTHING
                        """).param("id", DEMO_TENANT_ID).update();
    }

    protected DemoSeedSummary seedInsideTenantTransaction() {
        Integer existingAssets = jdbc.sql("SELECT COUNT(*) FROM assets WHERE tenant_id = :t")
                .param("t", DEMO_TENANT_ID)
                .query(Integer.class)
                .single();
        if (existingAssets >= 40) {
            int woCount = jdbc.sql("SELECT COUNT(*) FROM work_orders WHERE tenant_id = :t")
                    .param("t", DEMO_TENANT_ID)
                    .query(Integer.class)
                    .single();
            int partCount = jdbc.sql("SELECT COUNT(*) FROM parts WHERE tenant_id = :t")
                    .param("t", DEMO_TENANT_ID)
                    .query(Integer.class)
                    .single();
            int pmCount = jdbc.sql("SELECT COUNT(*) FROM pm_plans WHERE tenant_id = :t")
                    .param("t", DEMO_TENANT_ID)
                    .query(Integer.class)
                    .single();
            return new DemoSeedSummary(DEMO_TENANT_ID, 3, existingAssets, woCount, partCount, pmCount);
        }

        Instant now = Instant.now();
        UUID siteId = UUID.randomUUID();
        jdbc.sql("INSERT INTO sites (id, tenant_id, name) VALUES (:id, :t, 'Plant QRO-1')")
                .param("id", siteId)
                .param("t", DEMO_TENANT_ID)
                .update();

        // 1 plant root + 3 production lines + 12 assets/line = 40 assets total
        UUID plantRootId = insertAsset(siteId, null, "PLANT-QRO", "Queretaro Injection Plant", "A", now);
        List<UUID> pressIds = new ArrayList<>();
        int assetCount = 1;

        for (int line = 1; line <= 3; line++) {
            UUID lineId = insertAsset(siteId, plantRootId, "LINE-" + line, "Injection Line " + line, "A", now);
            assetCount++;
            for (int eq = 1; eq <= 6; eq++) {
                UUID pressId = insertAsset(
                        siteId,
                        lineId,
                        String.format("INJ-L%d-%02d", line, eq),
                        String.format("Hydraulic Press L%d-%02d (350T)", line, eq),
                        eq <= 2 ? "A" : "B",
                        now);
                pressIds.add(pressId);
                assetCount++;
                insertAsset(
                        siteId,
                        pressId,
                        String.format("AUX-L%d-%02d", line, eq),
                        String.format("Mold Chiller & Robot L%d-%02d", line, eq),
                        "C",
                        now);
                assetCount++;
            }
        }

        // ISO 14224 taxonomy
        UUID modeLeak = insertTaxonomy("MODE", "FM-LEAK", "Hydraulic Oil Leak");
        UUID modeHeat = insertTaxonomy("MODE", "FM-HEAT", "Barrel Overheating");
        UUID modeVib = insertTaxonomy("MODE", "FM-VIB", "Excessive Clamping Vibration");
        List<UUID> modes = List.of(modeLeak, modeHeat, modeVib);

        // Spare parts & stock location
        UUID cribId = UUID.randomUUID();
        jdbc.sql("INSERT INTO stock_locations (id, tenant_id, name) VALUES (:id, :t, 'Main Tool Crib')")
                .param("id", cribId)
                .param("t", DEMO_TENANT_ID)
                .update();

        String[][] partSpecs = {
            {"SEAL-VIT-45", "Viton Hydraulic Seal 45mm", "EA", "10", "32"},
            {"HTR-BAND-2KW", "Ceramic Heater Band 2kW", "EA", "6", "14"},
            {"BRG-6308", "Deep Groove Bearing 6308", "EA", "8", "20"},
            {"FILT-HYD-10U", "Hydraulic Return Filter 10um", "EA", "5", "12"},
            {"THERM-J-200", "Type-J Thermocouple 200mm", "EA", "8", "18"}
        };
        for (String[] p : partSpecs) {
            UUID pid = UUID.randomUUID();
            jdbc.sql("""
                            INSERT INTO parts (id, tenant_id, sku, name, unit, reorder_point)
                            VALUES (:id, :t, :sku, :name, :unit, :rp)
                            """)
                    .param("id", pid)
                    .param("t", DEMO_TENANT_ID)
                    .param("sku", p[0])
                    .param("name", p[1])
                    .param("unit", p[2])
                    .param("rp", Integer.parseInt(p[3]))
                    .update();
            jdbc.sql("""
                            INSERT INTO stock_levels (tenant_id, part_id, location_id, qty, reserved)
                            VALUES (:t, :pid, :lid, :qty, 0)
                            """)
                    .param("t", DEMO_TENANT_ID)
                    .param("pid", pid)
                    .param("lid", cribId)
                    .param("qty", Integer.parseInt(p[4]))
                    .update();
        }

        // 6 months (180 days) of realistic work orders: 36 historical + active WOs
        int woCount = 0;
        for (int i = 0; i < 36; i++) {
            int daysAgo = 180 - (i * 5);
            Instant created = now.minus(daysAgo, ChronoUnit.DAYS);
            boolean preventive = i % 3 == 0;
            boolean closed = daysAgo > 10;
            String status = closed ? "CLOSED" : (i % 2 == 0 ? "IN_PROGRESS" : "SCHEDULED");
            Instant started = closed || "IN_PROGRESS".equals(status) ? created.plus(2, ChronoUnit.HOURS) : null;
            Instant completed = closed ? created.plus(4, ChronoUnit.HOURS) : null;
            Instant closedAt = closed ? created.plus(6, ChronoUnit.HOURS) : null;
            int downtime = closed && !preventive ? 30 + (i % 5) * 15 : 0;
            UUID assetId = pressIds.get(i % pressIds.size());
            UUID modeId = !preventive ? modes.get(i % modes.size()) : null;

            jdbc.sql("""
                            INSERT INTO work_orders (
                                id, tenant_id, number, asset_id, type, title, priority, status,
                                requested_by, assigned_to, due_at, started_at, completed_at, closed_at,
                                failure_mode_id, downtime_min, created_at, version
                            )
                            VALUES (
                                :id, :t, :num, :aid, :type, :title, :prio, :status,
                                'demo-planner', 'demo-tech-1', :due, :started, :completed, :closedAt,
                                :mode, :dt, :created, 0
                            )
                            """)
                    .param("id", UUID.randomUUID())
                    .param("t", DEMO_TENANT_ID)
                    .param("num", String.format("WO-%06d", i + 1))
                    .param("aid", assetId)
                    .param("type", preventive ? "PREVENTIVE" : "CORRECTIVE")
                    .param(
                            "title",
                            preventive ? "Monthly Press PM Checklist #" + (i + 1) : "Corrective repair #" + (i + 1))
                    .param("prio", i % 4 == 0 ? "HIGH" : "MEDIUM")
                    .param("status", status)
                    .param("due", Timestamp.from(created.plus(3, ChronoUnit.DAYS)))
                    .param("started", started != null ? Timestamp.from(started) : null)
                    .param("completed", completed != null ? Timestamp.from(completed) : null)
                    .param("closedAt", closedAt != null ? Timestamp.from(closedAt) : null)
                    .param("mode", modeId)
                    .param("dt", downtime)
                    .param("created", Timestamp.from(created))
                    .update();
            woCount++;
        }

        jdbc.sql("""
                        INSERT INTO counters (tenant_id, name, value)
                        VALUES (:t, 'work_order', :val)
                        ON CONFLICT (tenant_id, name) DO UPDATE SET value = EXCLUDED.value
                        """).param("t", DEMO_TENANT_ID).param("val", (long) woCount).update();

        // 6 PM plans (2 per line)
        int pmCount = 0;
        for (int line = 0; line < 3; line++) {
            for (int k = 0; k < 2; k++) {
                UUID pressId = pressIds.get(line * 6 + k);
                jdbc.sql("""
                                INSERT INTO pm_plans (
                                    id, tenant_id, asset_id, name, trigger_type, rrule,
                                    lead_days, task_template, next_due_at, active
                                )
                                VALUES (
                                    :id, :t, :aid, :name, 'CALENDAR', 'FREQ=MONTHLY;INTERVAL=1',
                                    7, '["Check hydraulic pressure","Inspect safety interlocks","Lubricate tie bars"]'::jsonb,
                                    :nextDue, true
                                )
                                """)
                        .param("id", UUID.randomUUID())
                        .param("t", DEMO_TENANT_ID)
                        .param("aid", pressId)
                        .param("name", "Monthly Press PM L" + (line + 1) + "-" + (k + 1))
                        .param("nextDue", Timestamp.from(now.plus(10 + k, ChronoUnit.DAYS)))
                        .update();
                pmCount++;
            }
        }

        return new DemoSeedSummary(DEMO_TENANT_ID, 3, assetCount, woCount, partSpecs.length, pmCount);
    }

    private UUID insertAsset(
            UUID siteId, @Nullable UUID parentId, String code, String name, String criticality, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO assets (id, tenant_id, site_id, parent_id, code, name, criticality, status, created_at, version)
                        VALUES (:id, :t, :site, :parent, :code, :name, :crit, 'OPERATIONAL', :at, 0)
                        """)
                .param("id", id)
                .param("t", DEMO_TENANT_ID)
                .param("site", siteId)
                .param("parent", parentId)
                .param("code", code)
                .param("name", name)
                .param("crit", criticality)
                .param("at", Timestamp.from(now))
                .update();
        return id;
    }

    private UUID insertTaxonomy(String category, String code, String name) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO failure_taxonomy (id, tenant_id, category, code, name)
                        VALUES (:id, :t, :cat, :code, :name)
                        """)
                .param("id", id)
                .param("t", DEMO_TENANT_ID)
                .param("cat", category)
                .param("code", code)
                .param("name", name)
                .update();
        return id;
    }
}
