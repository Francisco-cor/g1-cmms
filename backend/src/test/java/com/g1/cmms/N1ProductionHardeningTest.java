package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.MeterDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.metering.TenantFeatureFlagService;
import com.g1.cmms.tenancy.IdempotencyService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.tenancy.TenantJobRunner;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * N1 (v1.0.0 GA) Production Hardening Verification against PostgreSQL 17 with forced RLS:
 * - AUD-04: Persistent per-tenant OpenFeature flags do not clobber other tenants
 * - AUD-05: Atomic Idempotency-Key under 8-thread concurrency + meter reading idempotency
 * - AUD-06: Multi-bucket meter PM catch-up & non-regressing readings
 * - AUD-07: Multi-hop asset hierarchy cycle rejection (409)
 * - AUD-08: Per-tenant fault isolation in TenantJobRunner
 * - AUD-09: Attachment RBAC/state/storage quota (429), WO priority allowlist, ETag 412, real metering quotas
 */
@SpringBootTest
@AutoConfigureMockMvc
class N1ProductionHardeningTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    TenantFeatureFlagService featureFlags;

    @Autowired
    IdempotencyService idempotencyService;

    @Autowired
    AssetService assetService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    TenantJobRunner tenantJobRunner;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void tenantFeatureFlagsAreStrictlyIsolatedAcrossTenants() {
        // Default values before overrides
        assertThat(featureFlags.isEnabled(TENANT_A, "silo_routing_enabled", false))
                .isFalse();
        assertThat(featureFlags.isEnabled(TENANT_B, "silo_routing_enabled", false))
                .isFalse();
        assertThat(featureFlags.isEnabled(TENANT_A, "ai_suggestions_enabled", true))
                .isTrue();
        assertThat(featureFlags.isEnabled(TENANT_B, "ai_suggestions_enabled", true))
                .isTrue();

        // Enable silo for Tenant A -> Tenant B stays false
        featureFlags.setFlagForTenant(TENANT_A, "silo_routing_enabled", true);
        assertThat(featureFlags.isEnabled(TENANT_A, "silo_routing_enabled", false))
                .isTrue();
        assertThat(featureFlags.isEnabled(TENANT_B, "silo_routing_enabled", false))
                .isFalse();

        // Disable ai_suggestions for Tenant B -> Tenant A remains true!
        featureFlags.setFlagForTenant(TENANT_B, "ai_suggestions_enabled", false);
        assertThat(featureFlags.isEnabled(TENANT_A, "ai_suggestions_enabled", true))
                .isTrue();
        assertThat(featureFlags.isEnabled(TENANT_B, "ai_suggestions_enabled", true))
                .isFalse();
        assertThat(featureFlags.isEnabled(TENANT_A, "silo_routing_enabled", false))
                .isTrue();
    }

    @Test
    void atomicIdempotencyPreventsDuplicateWorkOrdersUnder8ConcurrentRetries() throws Exception {
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        AssetDto asset = assetService.createAsset(
                TENANT_A, new AssetService.CreateAssetCommand(null, null, null, "N1-IDEMP", "Press", null, "A", null));
        TenantContext.clear();

        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        String key = "concurrent-wo-key-" + UUID.randomUUID();
        String hash = IdempotencyService.sha256("CONCURRENT_CREATE:" + asset.id());

        Set<UUID> returnedIds = new HashSet<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<WorkOrderDto>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
                    ready.countDown();
                    try {
                        go.await();
                        return idempotencyService.executeIdempotent(
                                TENANT_A,
                                key,
                                hash,
                                201,
                                () -> workOrderService.createWorkOrder(
                                        TENANT_A,
                                        new WorkOrderService.CreateWorkOrderCommand(
                                                asset.id(),
                                                WorkOrderType.CORRECTIVE,
                                                "Race retry WO",
                                                null,
                                                "HIGH",
                                                null,
                                                null,
                                                null),
                                        "admin-a"),
                                WorkOrderDto.class);
                    } finally {
                        TenantContext.clear();
                    }
                }));
            }
            ready.await();
            go.countDown();
            for (Future<WorkOrderDto> f : futures) {
                returnedIds.add(f.get().id());
            }
        }

        // Exact 1 unique WO ID across all 8 concurrent callers & exact 1 row in DB!
        assertThat(returnedIds).hasSize(1);
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        assertThat(workOrderService.listWorkOrders(TENANT_A, null, asset.id())).hasSize(1);
    }

    @Test
    void meterReadingSupportsIdempotencyKeyAndMultiBucketPmCatchup() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var techA = TestAuth.as(TENANT_A, "tech-a", Role.TECHNICIAN);

        String assetJson = mvc.perform(post("/api/v1/assets")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"code":"N1-MTR","name":"Compressor","criticality":"A"}"""))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        AssetDto asset = objectMapper.readValue(assetJson, AssetDto.class);

        String meterJson = mvc.perform(post("/api/v1/meters")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"RunHours","unit":"h"}""".formatted(asset.id())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        MeterDto meter = objectMapper.readValue(meterJson, MeterDto.class);

        // Create meter PM plan every 500 hours
        mvc.perform(post("/api/v1/pm-plans")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","name":"500h Service","triggerType":"METER","meterId":"%s","everyUnits":500,"leadDays":0}""".formatted(asset.id(), meter.id())))
                .andExpect(status().isCreated());

        // Jump straight to 1200h with Idempotency-Key -> creates BOTH METER-1 and METER-2!
        String key = "meter-offline-sync-1";
        mvc.perform(post("/api/v1/meters/{id}/readings", meter.id())
                        .with(techA)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":1200}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.lastValue").value(1200.0));

        // Replaying same Idempotency-Key returns cached reading without adding a 2nd meter_readings row
        mvc.perform(post("/api/v1/meters/{id}/readings", meter.id())
                        .with(techA)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":1200}"""))
                .andExpect(status().isCreated());

        // Same Idempotency-Key with different payload -> 422
        mvc.perform(post("/api/v1/meters/{id}/readings", meter.id())
                        .with(techA)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":1300}"""))
                .andExpect(status().isUnprocessableContent());

        // Exactly 1 reading recorded & 2 PM work orders generated (METER-1 and METER-2)
        mvc.perform(get("/api/v1/meters/{id}/readings", meter.id()).with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/v1/work-orders?assetId=" + asset.id()).with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void multiHopAssetHierarchyCycleIsRejectedWith409() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);

        AssetDto a = objectMapper.readValue(
                mvc.perform(post("/api/v1/assets")
                                .with(adminA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"code":"CYC-A","name":"Root A","criticality":"A"}"""))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                AssetDto.class);

        AssetDto b = objectMapper.readValue(
                mvc.perform(post("/api/v1/assets")
                                .with(adminA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"parentId":"%s","code":"CYC-B","name":"Child B","criticality":"B"}""".formatted(a.id())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                AssetDto.class);

        AssetDto c = objectMapper.readValue(
                mvc.perform(post("/api/v1/assets")
                                .with(adminA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"parentId":"%s","code":"CYC-C","name":"Grandchild C","criticality":"C"}""".formatted(b.id())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                AssetDto.class);

        // Setting A's parent to its grandchild C must fail with 409 Conflict!
        mvc.perform(patch("/api/v1/assets/{id}", a.id())
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"parentId":"%s"}""".formatted(c.id())))
                .andExpect(status().isConflict());

        // Tree still resolves cleanly without hanging
        mvc.perform(get("/api/v1/assets/{id}/tree", a.id()).with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.children[0].children[0].asset.code").value("CYC-C"));
    }

    @Test
    void tenantJobRunnerIsolatesPerTenantFailures() {
        List<UUID> succeeded = new ArrayList<>();
        tenantJobRunner.runForEachTenant("fault-isolation-test", tid -> {
            if (TENANT_A.equals(tid)) {
                throw new IllegalStateException("Simulated Tenant A quota failure");
            }
            succeeded.add(tid);
        });
        assertThat(succeeded).contains(TENANT_B).doesNotContain(TENANT_A);
        assertThat(TenantContext.currentTenantIdOrNull()).isNull();
    }

    @Test
    void attachmentAuthStorageQuotaWorkOrderPriorityEtagAndRealMeteringQuotas() throws Exception {
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var techAssigned = TestAuth.as(TENANT_A, "tech-assigned", Role.TECHNICIAN);
        var techOther = TestAuth.as(TENANT_A, "tech-other", Role.TECHNICIAN);

        // Set tight quotas: maxStorageMb = 2, maxWorkOrdersMonth = 7, maxAiCallsMonth = 9
        mvc.perform(put("/api/v1/metering/quotas")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"isolationTier":"POOL","maxWorkOrdersMonth":7,"maxStorageMb":2,"maxAiCallsMonth":9}"""))
                .andExpect(status().isOk());

        // Metering usage reflects real tenant_quotas values (not hardcoded 1000/500!)
        mvc.perform(get("/api/v1/metering/usage").with(adminA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxWorkOrdersMonth").value(7))
                .andExpect(jsonPath("$.maxAiCallsMonth").value(9));

        AssetDto asset = objectMapper.readValue(
                mvc.perform(post("/api/v1/assets")
                                .with(adminA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"code":"N1-WO","name":"Lathe","criticality":"B"}"""))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                AssetDto.class);

        // Invalid priority rejected -> 400
        mvc.perform(post("/api/v1/work-orders")
                        .with(adminA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","title":"Bad prio","priority":"URGENT_INVALID"}""".formatted(asset.id())))
                .andExpect(status().isBadRequest());

        WorkOrderDto wo = objectMapper.readValue(
                mvc.perform(post("/api/v1/work-orders")
                                .with(adminA)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"assetId":"%s","title":"Leak","priority":"HIGH","assignedTo":"tech-assigned"}""".formatted(asset.id())))
                        .andExpect(status().isCreated())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                WorkOrderDto.class);

        // Stale If-Match ETag on PATCH -> 412 Precondition Failed
        mvc.perform(patch("/api/v1/work-orders/{id}", wo.id())
                        .with(adminA)
                        .header(HttpHeaders.IF_MATCH, "\"999\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"priority":"LOW"}"""))
                .andExpect(status().isPreconditionFailed());

        // Unassigned technician cannot presign attachment -> 403
        mvc.perform(post("/api/v1/work-orders/{id}/attachments/presign", wo.id())
                        .with(techOther)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fileName":"photo.jpg","contentType":"image/jpeg","sizeBytes":1048576}"""))
                .andExpect(status().isForbidden());

        // Assigned technician uploads 2 MB -> succeeds (2 / 2 MB)
        mvc.perform(post("/api/v1/work-orders/{id}/attachments/presign", wo.id())
                        .with(techAssigned)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fileName":"photo1.jpg","contentType":"image/jpeg","sizeBytes":2097152}"""))
                .andExpect(status().isCreated());

        // Next 1 MB attachment exceeds 2 MB storage quota -> 429
        mvc.perform(post("/api/v1/work-orders/{id}/attachments/presign", wo.id())
                        .with(techAssigned)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"fileName":"photo2.jpg","contentType":"image/jpeg","sizeBytes":1048576}"""))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.title").value("Tenant Quota Exceeded"));
    }
}
