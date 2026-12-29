package com.g1.cmms;

import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.MeterDto;
import com.g1.cmms.preventive.PmPlanDto;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderTaskDto;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * E2 Domain Expansion & Cross-Tenant Verification:
 * - Sites, Asset Models, Meter Readings history
 * - WorkOrder PATCH, Checklist Tasks (including technician assignment rule)
 * - Presigned S3 Attachments (MIME & size validation, strict tenant prefix, storage metering)
 * - PM Plan PATCH (pause/resume & leadDays)
 * - Per-tenant Quota Enforcement (429 Quota Exceeded on work orders & AI suggestions)
 * - Audit Log API & 0 cross-tenant leaks across all new endpoints
 */
@SpringBootTest
@AutoConfigureMockMvc
class E2DomainExpansionTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @Test
    void sitesAssetModelsMeterHistoryTasksAttachmentsPmPatchAndCrossTenantIsolation() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var techA1 = TestAuth.as(TENANT_A, "tech-a1", Role.TECHNICIAN);
        var techA2 = TestAuth.as(TENANT_A, "tech-a2", Role.TECHNICIAN);
        var adminB = TestAuth.as(TENANT_B, "admin-b", Role.ADMIN);

        // 1. Sites & Asset Models
        String siteJson = mvc.perform(post("/api/v1/sites")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Plant Monterrey North"}"""))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String siteId = objectMapper.readTree(siteJson).get("id").asString();

        String modelJson = mvc.perform(post("/api/v1/asset-models")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"manufacturer":"Engel","model":"Victory 350T"}"""))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String modelId = objectMapper.readTree(modelJson).get("id").asString();

        // Duplicate model -> 409
        mvc.perform(post("/api/v1/asset-models")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"manufacturer":"Engel","model":"Victory 350T"}"""))
                .andExpect(status().isConflict());

        // Tenant B sees 0 sites & 0 asset models
        mvc.perform(get("/api/v1/sites").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/v1/asset-models").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // 2. Asset linked to Site + Model + Meter history
        String assetJson = mvc.perform(post("/api/v1/assets")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"siteId":"%s","assetModelId":"%s","code":"MTY-P1","name":"Engel Press 1","criticality":"A"}""".formatted(siteId, modelId)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        AssetDto asset = objectMapper.readValue(assetJson, AssetDto.class);

        String meterJson = mvc.perform(post("/api/v1/meters")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"Cycles","unit":"cycles"}""".formatted(asset.id())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        MeterDto meter = objectMapper.readValue(meterJson, MeterDto.class);

        mvc.perform(post("/api/v1/meters/{id}/readings", meter.id())
                        .with(techA1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":1200}"""))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/meters/{id}/readings", meter.id())
                        .with(techA1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":1450}"""))
                .andExpect(status().isCreated());

        mvc.perform(get("/api/v1/meters/{id}/readings?limit=10", meter.id()).with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].value").value(1450.0));
        mvc.perform(get("/api/v1/meters/{id}/readings", meter.id()).with(adminB))
                .andExpect(status().isNotFound());

        // 3. WorkOrder PATCH + Checklist Tasks
        String woJson = mvc.perform(post("/api/v1/work-orders")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","title":"Replace hydraulic hose","priority":"MEDIUM"}""".formatted(asset.id())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        WorkOrderDto wo = objectMapper.readValue(woJson, WorkOrderDto.class);

        mvc.perform(patch("/api/v1/work-orders/{id}", wo.id())
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority":"CRITICAL","assignedTo":"tech-a1"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.priority").value("CRITICAL"))
                .andExpect(jsonPath("$.assignedTo").value("tech-a1"));

        String taskJson = mvc.perform(post("/api/v1/work-orders/{id}/tasks", wo.id())
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"description":"Depressurize manifold"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.seq").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();
        WorkOrderTaskDto task = objectMapper.readValue(taskJson, WorkOrderTaskDto.class);

        // Unassigned technician -> 403; assigned technician -> 200 done=true
        mvc.perform(patch("/api/v1/work-orders/{id}/tasks/{taskId}", wo.id(), task.id())
                        .with(techA2)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"done":true}"""))
                .andExpect(status().isForbidden());

        mvc.perform(patch("/api/v1/work-orders/{id}/tasks/{taskId}", wo.id(), task.id())
                        .with(techA1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"done":true}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.done").value(true))
                .andExpect(jsonPath("$.doneBy").value("tech-a1"));

        // Tenant B cannot view or mutate tasks
        mvc.perform(get("/api/v1/work-orders/{id}/tasks", wo.id()).with(adminB)).andExpect(status().isNotFound());
        mvc.perform(patch("/api/v1/work-orders/{id}", wo.id())
                        .with(adminB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority":"LOW"}"""))
                .andExpect(status().isNotFound());

        // 4. Presigned S3 Attachments (validation + tenant prefix + storage metering)
        mvc.perform(post("/api/v1/work-orders/{id}/attachments/presign", wo.id())
                        .with(techA1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fileName":"malware.exe","contentType":"application/x-msdownload","sizeBytes":1024}"""))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/v1/work-orders/{id}/attachments/presign", wo.id())
                        .with(techA1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fileName":"hose_leak.jpg","contentType":"image/jpeg","sizeBytes":2097152}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.s3Key", startsWith("tenants/" + TENANT_A + "/work-orders/" + wo.id() + "/")));

        mvc.perform(get("/api/v1/work-orders/{id}/attachments", wo.id()).with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/work-orders/{id}/attachments", wo.id()).with(adminB))
                .andExpect(status().isNotFound());

        // 5. PM Plan PATCH (pause & adjust leadDays)
        String pmJson = mvc.perform(post("/api/v1/pm-plans")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"Quarterly Grease","triggerType":"CALENDAR","rrule":"FREQ=MONTHLY;INTERVAL=3","leadDays":5}""".formatted(asset.id())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        PmPlanDto pm = objectMapper.readValue(pmJson, PmPlanDto.class);

        mvc.perform(patch("/api/v1/pm-plans/{id}", pm.id())
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"active":false,"leadDays":14}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.leadDays").value(14));

        // 6. Audit log visible only to Tenant A ADMIN (empty for Tenant B)
        mvc.perform(get("/api/v1/audit-log").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/audit-log").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void enforcesPerTenantWorkOrderAndAiQuotasWith429() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var g2A = TestAuth.as(TENANT_A, "g2-service", Role.SERVICE_G2, Set.of("suggestions:write"));

        // Set tight quota: max 1 work order & max 1 AI call per month
        mvc.perform(put("/api/v1/metering/quotas")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"isolationTier":"POOL","maxWorkOrdersMonth":1,"maxStorageMb":100,"maxAiCallsMonth":1}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxWorkOrdersMonth").value(1));

        mvc.perform(get("/api/v1/metering/quotas").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxAiCallsMonth").value(1));

        String assetJson = mvc.perform(post("/api/v1/assets")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"Q-01","name":"Quota Press","criticality":"B"}"""))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String assetId = objectMapper.readTree(assetJson).get("id").asString();

        // 1st WO succeeds
        String woJson = mvc.perform(post("/api/v1/work-orders")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","title":"WO #1"}""".formatted(assetId)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String woId = objectMapper.readTree(woJson).get("id").asString();

        // 2nd WO exceeds monthly quota -> 429 Tenant Quota Exceeded
        mvc.perform(post("/api/v1/work-orders")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","title":"WO #2 over quota"}""".formatted(assetId)))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.title").value("Tenant Quota Exceeded"));

        // 1st AI suggestion succeeds; 2nd exceeds monthly AI quota -> 429
        mvc.perform(post("/api/v1/work-orders/{id}/suggestions", woId)
                        .with(g2A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"source":"G2","modelVersion":"1.0","payload":{"tip":"Check seal"}}"""))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/work-orders/{id}/suggestions", woId)
                        .with(g2A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"source":"G2","modelVersion":"1.0","payload":{"tip":"Over quota"}}"""))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.title").value("Tenant Quota Exceeded"));
    }
}
