package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.integration.CloudEventEnvelope;
import com.g1.cmms.integration.OutboxService;
import com.g1.cmms.integration.SuggestionController;
import com.g1.cmms.metering.TenantFeatureFlagService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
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
class F6SeniorPlatformIntegrationTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AssetService assetService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    TenantFeatureFlagService featureFlags;

    @Autowired
    OutboxService outboxService;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
        try (var c = openOwnerConnection();
                var st = c.createStatement()) {
            st.execute("""
                    TRUNCATE TABLE suggestions, tenant_usage_events, tenant_quotas,
                                   outbox_events, tenant_deletion_receipts RESTART IDENTITY CASCADE
                    """);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Test
    void g2SuggestionContractMeteringApiVersioningOpenFeatureAndVerifiablePurge() throws Exception {
        AssetDto assetA;
        WorkOrderDto woA;
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        try {
            assetA = assetService.createAsset(
                    TENANT_A,
                    new AssetService.CreateAssetCommand(null, null, null, "F6-A1", "Press F6", null, "A", null));
            woA = workOrderService.createWorkOrder(
                    TENANT_A,
                    new WorkOrderService.CreateWorkOrderCommand(
                            assetA.id(), WorkOrderType.CORRECTIVE, "Bearing noise", null, "HIGH", null, null, null),
                    "admin-a");
        } finally {
            TenantContext.clear();
        }

        TenantContext.set(TENANT_B, "admin-b", Role.ADMIN);
        try {
            assetService.createAsset(
                    TENANT_B,
                    new AssetService.CreateAssetCommand(null, null, null, "F6-B1", "Press B", null, "B", null));
        } finally {
            TenantContext.clear();
        }

        var g2ServiceA = TestAuth.as(TENANT_A, "g2-assistant", Role.SERVICE_G2, Set.of("suggestions:write"));
        var g2ServiceB = TestAuth.as(TENANT_B, "g2-assistant", Role.SERVICE_G2, Set.of("suggestions:write"));
        var plannerA = TestAuth.as(TENANT_A, "planner-a", Role.PLANNER);
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var adminB = TestAuth.as(TENANT_B, "admin-b", Role.ADMIN);

        // 1. G2 submits suggestion for Tenant A WO -> 201 PENDING
        String sugJson = mvc.perform(post("/api/v1/work-orders/{id}/suggestions", woA.id())
                        .with(g2ServiceA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "source": "G2-ASSISTANT",
                                  "modelVersion": "g2-rag-2026.12",
                                  "payload": {"recommendedPart": "BRG-6205", "confidence": 0.91}
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        SuggestionController.SuggestionDto suggestion =
                objectMapper.readValue(sugJson, SuggestionController.SuggestionDto.class);

        // Cross-tenant G2 service account gets 404 on Tenant A WO
        mvc.perform(post("/api/v1/work-orders/{id}/suggestions", woA.id())
                        .with(g2ServiceB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"source":"G2","modelVersion":"1","payload":{}}"""))
                .andExpect(status().isNotFound());

        // Human planner accepts suggestion -> ACCEPTED
        mvc.perform(post("/api/v1/suggestions/{id}/decision", suggestion.id())
                        .with(plannerA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"decision":"ACCEPTED"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.decidedBy").value("planner-a"));

        // 2. OpenFeature per-tenant targeting
        featureFlags.setFlagForTenant(TENANT_A, "silo_routing_enabled", true);
        assertThat(featureFlags.isEnabled(TENANT_A, "silo_routing_enabled", false))
                .isTrue();

        // 3. Metering v1 emits RFC 8594 Deprecation + Sunset headers; v2 returns enriched schema
        mvc.perform(get("/api/v1/metering/usage").with(adminA))
                .andExpect(status().isOk())
                .andExpect(header().string("Deprecation", "true"))
                .andExpect(header().exists("Sunset"))
                .andExpect(jsonPath("$.workOrdersThisMonth").value(1))
                .andExpect(jsonPath("$.aiSuggestionsThisMonth").value(1));

        mvc.perform(get("/api/v2/metering/usage").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.apiVersion").value("2.0"))
                .andExpect(jsonPath("$.usage.aiSuggestionsThisMonth").value(1));

        // 4. CloudEvents contract schema fields check
        CloudEventEnvelope env = CloudEventEnvelope.of(
                UUID.randomUUID(),
                TENANT_A,
                "com.g1.cmms.workorder.created",
                "1.0",
                Instant.now(),
                Map.of("number", "WO-000001"));
        assertThat(env.specversion()).isEqualTo("1.0");
        assertThat(env.tenantid()).isEqualTo(TENANT_A.toString());
        assertThat(env.dataschema()).endsWith("/v1.0.json");

        // 5. Verifiable tenant purge wipes Tenant A data, records SHA-256 receipt, leaves Tenant B intact!
        mvc.perform(delete("/api/v1/tenant/purge").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purgedTenantId").value(TENANT_A.toString()))
                .andExpect(jsonPath("$.rowsDeletedByTable.assets").value(1))
                .andExpect(jsonPath("$.rowsDeletedByTable.work_orders").value(1))
                .andExpect(jsonPath("$.receiptSha256").isNotEmpty());

        // Tenant A assets are now 0; Tenant B still has its 1 asset!
        mvc.perform(get("/api/v1/assets").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/assets").with(adminB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
    }
}
