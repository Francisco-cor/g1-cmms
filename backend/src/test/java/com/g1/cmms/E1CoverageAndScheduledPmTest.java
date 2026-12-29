package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.preventive.internal.ScheduledPmJob;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class E1CoverageAndScheduledPmTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AssetService assetService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    ScheduledPmJob scheduledPmJob;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
        try (var c = openOwnerConnection();
                var st = c.createStatement()) {
            st.execute("TRUNCATE TABLE idempotency_keys, shedlock RESTART IDENTITY CASCADE");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void idempotentTransitionsTaxonomyAndScheduledPmJob() throws Exception {
        var admin = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);

        // Failure taxonomy HTTP endpoints (all categories & filter)
        mvc.perform(post("/api/v1/failure-taxonomy")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"category":"CAUSE","code":"FC-LUB","name":"Poor Lubrication"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("FC-LUB"));
        mvc.perform(post("/api/v1/failure-taxonomy")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"category":"INVALID","code":"X","name":"Bad"}"""))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/failure-taxonomy?category=CAUSE").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/failure-taxonomy").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        AssetDto asset = assetService.createAsset(
                TENANT_A,
                new AssetService.CreateAssetCommand(null, null, null, "PM-HTTP-1", "Chiller", null, "B", null));
        TenantContext.clear();

        // Create WO and test Idempotency-Key on transitions (second identical call replays 200 instead of 409!)
        String woJson = mvc.perform(post("/api/v1/work-orders")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","title":"Check compressor"}""".formatted(asset.id())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        WorkOrderDto wo = objectMapper.readValue(woJson, WorkOrderDto.class);

        String transBody = """
                {"to":"APPROVED","note":"Idempotent approve"}""";
        mvc.perform(post("/api/v1/work-orders/{id}/transitions", wo.id())
                        .with(admin)
                        .header("Idempotency-Key", "trans-approve-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        mvc.perform(post("/api/v1/work-orders/{id}/transitions", wo.id())
                        .with(admin)
                        .header("Idempotency-Key", "trans-approve-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(transBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));

        // PM plan HTTP creation + validation failures + ScheduledPmJob execution
        mvc.perform(post("/api/v1/pm-plans")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "assetId":"%s",
                                  "name":"Weekly Chiller Check",
                                  "triggerType":"CALENDAR",
                                  "rrule":"FREQ=WEEKLY;INTERVAL=1",
                                  "leadDays":7,
                                  "taskTemplate":["Check coolant level"],
                                  "nextDueAt":"%s"
                                }
                                """.formatted(
                                asset.id(), Instant.now().plusSeconds(3600).toString())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Weekly Chiller Check"));

        mvc.perform(post("/api/v1/pm-plans")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"Bad Cal","triggerType":"CALENDAR","leadDays":1}""".formatted(asset.id())))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/pm-plans")
                        .with(admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"Bad Meter","triggerType":"METER","leadDays":1}""".formatted(asset.id())))
                .andExpect(status().isBadRequest());

        scheduledPmJob.runHourly();
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        assertThat(workOrderService.listWorkOrders(TENANT_A, null, asset.id())).hasSize(2); // 1 corrective + 1 PM
    }
}
