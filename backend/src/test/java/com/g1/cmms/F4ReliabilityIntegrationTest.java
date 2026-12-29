package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.integration.OutboxService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.tenancy.TenantRateLimitFilter;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * F4 Exit Criteria Verification:
 * - Outbox crash recovery: 1,000 events with simulated crash before publish -> 0 lost events after restart/retry.
 * - Idempotency-Key: identical replay returns cached response; conflicting body returns 422.
 * - Per-tenant Bucket4j rate limit: returns 429 + Retry-After for Tenant A without affecting Tenant B.
 */
@SpringBootTest
@AutoConfigureMockMvc
class F4ReliabilityIntegrationTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    AssetService assetService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    OutboxService outboxService;

    @Autowired
    TenantRateLimitFilter rateLimitFilter;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
        try (var c = openOwnerConnection();
                var st = c.createStatement()) {
            st.execute("TRUNCATE TABLE outbox_events, idempotency_keys RESTART IDENTITY CASCADE");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        rateLimitFilter.clearAll();
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
        rateLimitFilter.clearAll();
    }

    @Test
    void outboxDelivers1000EventsWithZeroLossUnderSimulatedCrashes() {
        Set<String> deliveredIds = ConcurrentHashMap.newKeySet();
        AtomicInteger callCounter = new AtomicInteger();

        // Simulate crash on every odd delivery attempt (50% crash rate between commit and publish!)
        outboxService.setPublisher(env -> {
            if (callCounter.incrementAndGet() % 2 == 1) {
                throw new RuntimeException("Simulated process crash before broker ACK");
            }
            deliveredIds.add(env.id());
        });

        TenantContext.set(TENANT_A, "outbox-tester", Role.ADMIN);
        for (int i = 0; i < 1_000; i++) {
            outboxService.enqueue(
                    UUID.randomUUID(),
                    TENANT_A,
                    "com.g1.cmms.workorder.created",
                    "wo-" + i,
                    "1.0",
                    Instant.now(),
                    Map.of("index", i));
        }

        // Keep retrying until all PENDING rows drain (simulating restart & relay loop)
        int rounds = 0;
        while (outboxService.countByStatus(TENANT_A, "PENDING") > 0 && rounds < 20) {
            outboxService.flushPendingForTenant(TENANT_A, 500);
            rounds++;
        }

        assertThat(outboxService.countByStatus(TENANT_A, "PENDING")).isZero();
        assertThat(outboxService.countByStatus(TENANT_A, "PUBLISHED")).isEqualTo(1_000);
        assertThat(deliveredIds).hasSize(1_000);
    }

    @Test
    void idempotencyKeyReplaysSameResponseAndRejectsPayloadMismatchWith422() throws Exception {
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        AssetDto asset = assetService.createAsset(
                TENANT_A, new AssetService.CreateAssetCommand(null, null, null, "IDEMP-1", "Press 1", null, "A", null));
        TenantContext.clear();

        var admin = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        String body = """
                {"assetId":"%s","type":"CORRECTIVE","title":"Offline queued failure"}""".formatted(asset.id());

        String first = mvc.perform(post("/api/v1/work-orders")
                        .with(admin)
                        .header("Idempotency-Key", "offline-sync-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        WorkOrderDto firstWo = objectMapper.readValue(first, WorkOrderDto.class);

        // Replay with same Idempotency-Key & identical body -> returns exact same WO ID (no duplicate!)
        String second = mvc.perform(post("/api/v1/work-orders")
                        .with(admin)
                        .header("Idempotency-Key", "offline-sync-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        WorkOrderDto secondWo = objectMapper.readValue(second, WorkOrderDto.class);
        assertThat(secondWo.id()).isEqualTo(firstWo.id());

        // Same key with DIFFERENT payload -> 422 Unprocessable Content
        mvc.perform(post("/api/v1/work-orders")
                        .with(admin)
                        .header("Idempotency-Key", "offline-sync-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"assetId":"%s","type":"CORRECTIVE","title":"Tampered title"}""".formatted(asset.id())))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("Idempotency Key Conflict"));
    }

    @Test
    void perTenantRateLimiterReturns429WithRetryAfterWithoutBlockingOtherTenants() throws Exception {
        rateLimitFilter.resetForTenant(TENANT_A, 2);
        var adminA = TestAuth.as(TENANT_A, "admin-a", Role.ADMIN);
        var adminB = TestAuth.as(TENANT_B, "admin-b", Role.ADMIN);

        mvc.perform(get("/api/v1/assets").with(adminA)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/assets").with(adminA)).andExpect(status().isOk());

        // 3rd request for Tenant A exceeds bucket -> 429 + Retry-After
        mvc.perform(get("/api/v1/assets").with(adminA))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.title").value("Too Many Requests"));

        // Tenant B is completely unaffected!
        mvc.perform(get("/api/v1/assets").with(adminB)).andExpect(status().isOk());
    }
}
