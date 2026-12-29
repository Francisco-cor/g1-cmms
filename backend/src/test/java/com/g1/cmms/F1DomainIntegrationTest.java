package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.MeterDto;
import com.g1.cmms.inventory.PartAction;
import com.g1.cmms.inventory.PartDto;
import com.g1.cmms.inventory.StockLevelDto;
import com.g1.cmms.inventory.internal.InventoryService;
import com.g1.cmms.preventive.PmPlanDto;
import com.g1.cmms.preventive.TriggerType;
import com.g1.cmms.preventive.internal.PreventiveService;
import com.g1.cmms.reporting.KpiReportDto;
import com.g1.cmms.reporting.internal.ReportingService;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderStateMachine;
import com.g1.cmms.workorders.WorkOrderStatus;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class F1DomainIntegrationTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PreventiveService preventiveService;

    @Autowired
    InventoryService inventoryService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    ReportingService reportingService;

    @BeforeEach
    void resetData() {
        jdbc.sql("""
                TRUNCATE TABLE pm_occurrences, pm_plans, stock_movements, stock_levels,
                               stock_locations, parts, work_order_tasks, work_order_events,
                               work_orders, meter_readings, meters, assets, asset_models,
                               sites, failure_taxonomy, counters RESTART IDENTITY CASCADE
                """).update();
    }

    @Test
    void assetHierarchyCursorPaginationAndEtagConflict412() throws Exception {
        String rootJson = mvc.perform(post("/api/v1/assets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"LINE-1","name":"Injection Line 1","criticality":"A"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andReturn()
                .getResponse()
                .getContentAsString();
        AssetDto root = objectMapper.readValue(rootJson, AssetDto.class);

        String childJson = mvc.perform(post("/api/v1/assets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"parentId":"%s","code":"INJ-101","name":"Press 101","criticality":"A"}
                                """.formatted(root.id())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        AssetDto child = objectMapper.readValue(childJson, AssetDto.class);

        mvc.perform(get("/api/v1/assets/{id}/tree", root.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.asset.code").value("LINE-1"))
                .andExpect(jsonPath("$.children[0].asset.code").value("INJ-101"));

        // Valid If-Match updates and increments ETag to "1"
        mvc.perform(patch("/api/v1/assets/{id}", child.id())
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Press 101 Upgraded"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.name").value("Press 101 Upgraded"));

        // Stale ETag must return 412 Precondition Failed with RFC 9457 Problem Details
        mvc.perform(patch("/api/v1/assets/{id}", child.id())
                        .header(HttpHeaders.IF_MATCH, "\"0\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Stale Write"}
                                """))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.title").value("Precondition Failed"))
                .andExpect(jsonPath("$.status").value(412));

        // Cursor pagination with limit=1
        String page1 = mvc.perform(get("/api/v1/assets?limit=1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String cursor = objectMapper.readTree(page1).get("nextCursor").asString();

        mvc.perform(get("/api/v1/assets?limit=1&cursor=" + cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test
    void workOrderLifecycleInvalidTransitionsReturn409ProblemDetailsAndKpisWork() throws Exception {
        UUID tenantId = TenantContext.DEFAULT_TENANT_ID;
        String assetRes = mvc.perform(post("/api/v1/assets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"PUMP-01","name":"Hydraulic Pump","criticality":"A"}
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID assetId = objectMapper.readValue(assetRes, AssetDto.class).id();

        WorkOrderService.TaxonomyItemDto mode =
                workOrderService.createTaxonomyItem(tenantId, "MODE", "FM-LEAK", "Hydraulic Leak");

        String woRes = mvc.perform(post("/api/v1/work-orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","type":"CORRECTIVE","title":"Main seal leak","priority":"HIGH"}
                                """.formatted(assetId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REQUESTED"))
                .andExpect(jsonPath("$.number").value("WO-000001"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID woId = objectMapper.readValue(woRes, WorkOrderDto.class).id();

        // Reject all disallowed transitions from REQUESTED with 409 RFC 9457 Problem Details
        for (WorkOrderStatus target : WorkOrderStatus.values()) {
            if (!WorkOrderStateMachine.isAllowed(WorkOrderStatus.REQUESTED, target)) {
                mvc.perform(post("/api/v1/work-orders/{id}/transitions", woId)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"to":"%s"}
                                        """.formatted(target.name())))
                        .andExpect(status().isConflict())
                        .andExpect(jsonPath("$.title").value("Domain Conflict"))
                        .andExpect(jsonPath("$.status").value(409));
            }
        }

        // Full valid lifecycle: REQUESTED -> APPROVED -> SCHEDULED -> IN_PROGRESS -> ON_HOLD(PARTS) -> IN_PROGRESS ->
        // COMPLETED -> CLOSED
        transitionHttp(woId, """
                {"to":"APPROVED","note":"Approved by planner"}""");
        transitionHttp(woId, """
                {"to":"SCHEDULED","assignedTo":"tech-01"}""");
        transitionHttp(woId, """
                {"to":"IN_PROGRESS"}""");
        transitionHttp(woId, """
                {"to":"ON_HOLD","holdReason":"PARTS","note":"Waiting on O-ring"}""");
        transitionHttp(woId, """
                {"to":"IN_PROGRESS","note":"Part arrived"}""");
        transitionHttp(woId, """
                {"to":"COMPLETED","failureModeId":"%s","downtimeMin":45,"note":"Seal replaced"}""".formatted(mode.id()));
        transitionHttp(woId, """
                {"to":"CLOSED","note":"Verified by QA"}""");

        // Verify append-only event log has 8 events (creation + 7 transitions)
        mvc.perform(get("/api/v1/work-orders/{id}/events", woId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8));

        // Verify KPIs
        KpiReportDto kpis = reportingService.computeKpis(
                tenantId, Instant.now().minus(1, ChronoUnit.DAYS), Instant.now().plus(1, ChronoUnit.DAYS));
        assertThat(kpis.mttrMinutes()).isEqualTo(45.0);
        assertThat(kpis.failuresByMode()).hasSize(1);
        assertThat(kpis.failuresByMode().getFirst().code()).isEqualTo("FM-LEAK");
    }

    @Test
    void preventiveGenerationIsIdempotentForCalendarAndMeterPlans() throws Exception {
        UUID tenantId = TenantContext.DEFAULT_TENANT_ID;
        String assetRes = mvc.perform(post("/api/v1/assets")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"COMP-01","name":"Air Compressor","criticality":"B"}
                                """))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID assetId = objectMapper.readValue(assetRes, AssetDto.class).id();

        Instant now = Instant.parse("2026-06-10T00:00:00Z");
        PmPlanDto calPlan = preventiveService.createPlan(
                tenantId,
                new PreventiveService.CreatePmPlanCommand(
                        assetId,
                        "Monthly filter inspection",
                        TriggerType.CALENDAR,
                        "FREQ=MONTHLY;INTERVAL=1",
                        null,
                        null,
                        7,
                        List.of("Inspect intake filter", "Drain condensate"),
                        Instant.parse("2026-06-15T00:00:00Z")));

        // Preview returns upcoming dates
        mvc.perform(get(
                        "/api/v1/pm-plans/{id}/preview?from=2026-06-01T00:00:00Z&to=2026-09-01T00:00:00Z",
                        calPlan.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        // Run generation twice at same timestamp -> second run produces 0 duplicates
        List<WorkOrderDto> first = preventiveService.generateDueCalendarWorkOrders(tenantId, now);
        List<WorkOrderDto> second = preventiveService.generateDueCalendarWorkOrders(tenantId, now);
        assertThat(first).hasSize(1);
        assertThat(second).isEmpty();

        // Meter-triggered PM plan
        String meterRes = mvc.perform(post("/api/v1/meters")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"Runtime Hours","unit":"h"}
                                """.formatted(assetId)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID meterId = objectMapper.readValue(meterRes, MeterDto.class).id();

        preventiveService.createPlan(
                tenantId,
                new PreventiveService.CreatePmPlanCommand(
                        assetId,
                        "500h Oil Change",
                        TriggerType.METER,
                        null,
                        meterId,
                        500.0,
                        0,
                        List.of("Change synthetic oil"),
                        null));

        // Posting 520h triggers bucket 1 once; posting 530h stays in bucket 1 -> 0 duplicates
        mvc.perform(post("/api/v1/meters/{id}/readings", meterId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":520.0}"""))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/meters/{id}/readings", meterId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":530.0}"""))
                .andExpect(status().isCreated());

        List<WorkOrderDto> allWos = workOrderService.listWorkOrders(tenantId, null, assetId);
        assertThat(allWos).hasSize(2); // 1 calendar + 1 meter
    }

    @Test
    void inventoryLedgerReserveReleaseIssueFlow() {
        UUID tenantId = TenantContext.DEFAULT_TENANT_ID;
        UUID assetId = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO assets (id, tenant_id, code, name, criticality, status) VALUES (:id, :t, 'M-1', 'Motor 1', 'A', 'OPERATIONAL')")
                .param("id", assetId)
                .param("t", tenantId)
                .update();
        WorkOrderDto wo = workOrderService.createWorkOrder(
                tenantId,
                new WorkOrderService.CreateWorkOrderCommand(
                        assetId, WorkOrderType.CORRECTIVE, "Replace bearing", null, "HIGH", null, null, null),
                "planner-1");

        PartDto part = inventoryService.createPart(tenantId, "BRG-6205", "Deep Groove Bearing 6205", "EA", 2);
        InventoryService.StockLocationDto loc = inventoryService.createLocation(tenantId, "Main Crib");
        inventoryService.receiveStock(tenantId, part.id(), loc.id(), 5, "clerk-1");

        StockLevelDto afterReserve =
                workOrderService.applyPart(tenantId, wo.id(), part.id(), loc.id(), 3, PartAction.RESERVE, "tech-1");
        assertThat(afterReserve.qty()).isEqualTo(5);
        assertThat(afterReserve.reserved()).isEqualTo(3);

        StockLevelDto afterRelease =
                workOrderService.applyPart(tenantId, wo.id(), part.id(), loc.id(), 1, PartAction.RELEASE, "tech-1");
        assertThat(afterRelease.reserved()).isEqualTo(2);

        StockLevelDto afterIssue =
                workOrderService.applyPart(tenantId, wo.id(), part.id(), loc.id(), 3, PartAction.ISSUE, "tech-1");
        assertThat(afterIssue.qty()).isEqualTo(2);
        assertThat(afterIssue.reserved()).isEqualTo(0);

        assertThat(inventoryService.listMovements(tenantId, part.id())).hasSize(4);
    }

    private void transitionHttp(UUID woId, String body) throws Exception {
        mvc.perform(post("/api/v1/work-orders/{id}/transitions", woId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }
}
