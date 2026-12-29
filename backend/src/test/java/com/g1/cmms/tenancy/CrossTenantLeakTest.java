package com.g1.cmms.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.TestAuth;
import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.MeterDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.inventory.PartDto;
import com.g1.cmms.inventory.internal.InventoryService;
import com.g1.cmms.preventive.PmPlanDto;
import com.g1.cmms.preventive.TriggerType;
import com.g1.cmms.preventive.internal.PreventiveService;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/**
 * F2 Exit Criterion — Cross-Tenant Leak Suite:
 * Creates resources in Tenant A and attempts reads & writes as Tenant B on every endpoint.
 * Asserts 404 Not Found (never 403) and 0 rows mutated in Tenant A, plus background job isolation.
 */
@SpringBootTest
@AutoConfigureMockMvc
class CrossTenantLeakTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    AssetService assetService;

    @Autowired
    InventoryService inventoryService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    PreventiveService preventiveService;

    @Autowired
    TenantJobRunner jobRunner;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void tenantBCannotReadOrMutateAnyTenantAResource() throws Exception {
        AssetDto assetA;
        MeterDto meterA;
        PartDto partA;
        InventoryService.StockLocationDto locA;
        WorkOrderDto woA;
        PmPlanDto pmA;

        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        try {
            assetA = assetService.createAsset(
                    TENANT_A,
                    new AssetService.CreateAssetCommand(null, null, null, "A-001", "Press Alpha", null, "A", null));
            meterA = assetService.createMeter(TENANT_A, new AssetService.CreateMeterCommand(assetA.id(), "Hours", "h"));
            partA = inventoryService.createPart(TENANT_A, "SKU-A1", "Bearing Alpha", "EA", 2);
            locA = inventoryService.createLocation(TENANT_A, "Alpha Crib");
            inventoryService.receiveStock(TENANT_A, partA.id(), locA.id(), 10, "admin-a");
            woA = workOrderService.createWorkOrder(
                    TENANT_A,
                    new WorkOrderService.CreateWorkOrderCommand(
                            assetA.id(),
                            WorkOrderType.CORRECTIVE,
                            "Secret Plant A Breakdown",
                            null,
                            "HIGH",
                            null,
                            null,
                            null),
                    "admin-a");
            pmA = preventiveService.createPlan(
                    TENANT_A,
                    new PreventiveService.CreatePmPlanCommand(
                            assetA.id(),
                            "Alpha Monthly PM",
                            TriggerType.CALENDAR,
                            "FREQ=MONTHLY;INTERVAL=1",
                            null,
                            null,
                            7,
                            List.of("Inspect"),
                            Instant.parse("2026-06-15T00:00:00Z")));
        } finally {
            TenantContext.clear();
        }

        var adminB = TestAuth.as(TENANT_B, "admin-b", Role.ADMIN);

        // 1. Lists as Tenant B must be completely empty
        mvc.perform(get("/api/v1/assets").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/work-orders").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/parts").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/pm-plans").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // 2. Direct ID reads of Tenant A resources as Tenant B MUST return 404 (not 403!)
        mvc.perform(get("/api/v1/assets/{id}", assetA.id()).with(adminB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/assets/{id}/tree", assetA.id()).with(adminB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/work-orders/{id}", woA.id()).with(adminB)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/work-orders/{id}/events", woA.id()).with(adminB))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/parts/{id}/movements", partA.id()).with(adminB))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/pm-plans/{id}/preview?from=2026-06-01T00:00:00Z&to=2026-09-01T00:00:00Z", pmA.id())
                        .with(adminB))
                .andExpect(status().isNotFound());

        // 3. Cross-tenant mutations MUST return 404 and mutate 0 rows in Tenant A
        mvc.perform(patch("/api/v1/assets/{id}", assetA.id())
                        .with(adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Hijacked by B"}"""))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/work-orders")
                        .with(adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","title":"Cross-tenant WO"}""".formatted(assetA.id())))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/work-orders/{id}/transitions", woA.id())
                        .with(adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"to":"CANCELLED"}"""))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/work-orders/{id}/parts", woA.id())
                        .with(adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"partId":"%s","locationId":"%s","qty":5,"action":"ISSUE"}""".formatted(partA.id(), locA.id())))
                .andExpect(status().isNotFound());

        mvc.perform(post("/api/v1/meters/{id}/readings", meterA.id())
                        .with(adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":9999}"""))
                .andExpect(status().isNotFound());

        // 4. Verify 0 rows were modified in Tenant A
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        try {
            assertThat(assetService
                            .findById(TENANT_A, assetA.id())
                            .orElseThrow()
                            .name())
                    .isEqualTo("Press Alpha");
            assertThat(workOrderService
                            .findById(TENANT_A, woA.id())
                            .orElseThrow()
                            .status()
                            .name())
                    .isEqualTo("REQUESTED");
            assertThat(inventoryService
                            .getLevel(TENANT_A, partA.id(), locA.id())
                            .orElseThrow()
                            .qty())
                    .isEqualTo(10);
            assertThat(assetService
                            .findMeterById(TENANT_A, meterA.id())
                            .orElseThrow()
                            .lastValue())
                    .isEqualTo(0.0);
        } finally {
            TenantContext.clear();
        }
    }

    @Test
    void backgroundPmJobForTenantADoesNotTouchTenantB() {
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        try {
            AssetDto assetA = assetService.createAsset(
                    TENANT_A,
                    new AssetService.CreateAssetCommand(null, null, null, "JOB-A", "Press A", null, "A", null));
            preventiveService.createPlan(
                    TENANT_A,
                    new PreventiveService.CreatePmPlanCommand(
                            assetA.id(),
                            "Job PM A",
                            TriggerType.CALENDAR,
                            "FREQ=MONTHLY;INTERVAL=1",
                            null,
                            null,
                            7,
                            List.of("Check A"),
                            Instant.parse("2026-06-15T00:00:00Z")));
        } finally {
            TenantContext.clear();
        }

        TenantContext.set(TENANT_B, "admin-b", Role.ADMIN);
        try {
            AssetDto assetB = assetService.createAsset(
                    TENANT_B,
                    new AssetService.CreateAssetCommand(null, null, null, "JOB-B", "Press B", null, "A", null));
            preventiveService.createPlan(
                    TENANT_B,
                    new PreventiveService.CreatePmPlanCommand(
                            assetB.id(),
                            "Job PM B",
                            TriggerType.CALENDAR,
                            "FREQ=MONTHLY;INTERVAL=1",
                            null,
                            null,
                            7,
                            List.of("Check B"),
                            Instant.parse("2026-06-15T00:00:00Z")));
        } finally {
            TenantContext.clear();
        }

        // Run PM job ONLY for Tenant A
        Instant clock = Instant.parse("2026-06-10T00:00:00Z");
        List<WorkOrderDto> generatedA = jobRunner.runAsTenant(
                TENANT_A, "pm-job", () -> preventiveService.generateDueCalendarWorkOrders(TENANT_A, clock));
        assertThat(generatedA).hasSize(1);

        // Tenant B MUST still have 0 generated work orders
        List<WorkOrderDto> bWorkOrders =
                jobRunner.runAsTenant(TENANT_B, "check-b", () -> workOrderService.listWorkOrders(TENANT_B, null, null));
        assertThat(bWorkOrders).isEmpty();
    }
}
