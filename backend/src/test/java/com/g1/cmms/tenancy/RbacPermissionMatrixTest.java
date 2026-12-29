package com.g1.cmms.tenancy;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.TestAuth;
import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderStatus;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvFileSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class RbacPermissionMatrixTest extends PostgresTestBase {

    @Autowired
    MockMvc mvc;

    @Autowired
    AssetService assetService;

    @Autowired
    WorkOrderService workOrderService;

    private UUID seededAssetId;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
        TenantContext.set(TENANT_A, "admin-a", Role.ADMIN);
        try {
            AssetDto asset = assetService.createAsset(
                    TENANT_A,
                    new AssetService.CreateAssetCommand(null, null, null, "RBAC-01", "Press 1", null, "A", null));
            seededAssetId = asset.id();
        } finally {
            TenantContext.clear();
        }
    }

    @ParameterizedTest
    @CsvFileSource(resources = "/rbac-matrix.csv", numLinesToSkip = 1)
    void verifiesRoleByEndpointMatrix(Role role, String method, String path, int expectedStatus) throws Exception {
        var auth = TestAuth.as(TENANT_A, "user-" + role.name(), role);
        if ("GET".equals(method)) {
            mvc.perform(get(path).with(auth)).andExpect(status().is(expectedStatus));
        } else {
            String payload = switch (path) {
                case "/api/v1/assets" -> """
                        {"code":"NEW-%s","name":"Asset %s","criticality":"B"}""".formatted(role.name(), role.name());
                case "/api/v1/work-orders" -> """
                        {"assetId":"%s","title":"WO by %s"}""".formatted(seededAssetId, role.name());
                case "/api/v1/parts" -> """
                        {"sku":"SKU-%s","name":"Part %s","unit":"EA","reorderPoint":1}""".formatted(role.name(), role.name());
                case "/api/v1/sites" -> """
                        {"name":"Site-%s"}""".formatted(role.name());
                default -> "{}";
            };
            mvc.perform(post(path)
                            .with(auth)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().is(expectedStatus));
        }
    }

    @Test
    void enforcesDomainRulesForTechnicianAndRequesterAndUnauthenticated401() throws Exception {
        // Unauthenticated request returns 401 RFC 9457
        mvc.perform(get("/api/v1/assets"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.title").value("Unauthorized"));

        // Requester 1 creates WO-1; Requester 2 creates WO-2
        WorkOrderDto wo1;
        WorkOrderDto wo2;
        TenantContext.set(TENANT_A, "req-1", Role.ADMIN);
        try {
            wo1 = workOrderService.createWorkOrder(
                    TENANT_A,
                    new WorkOrderService.CreateWorkOrderCommand(
                            seededAssetId, WorkOrderType.CORRECTIVE, "Req 1 Issue", null, "MEDIUM", null, null, null),
                    "req-1");
            workOrderService.transition(
                    TENANT_A,
                    wo1.id(),
                    new WorkOrderService.TransitionCommand(
                            WorkOrderStatus.APPROVED, null, null, null, null, null, null, null, null),
                    "planner-1");
            workOrderService.transition(
                    TENANT_A,
                    wo1.id(),
                    new WorkOrderService.TransitionCommand(
                            WorkOrderStatus.SCHEDULED, null, null, "tech-1", null, null, null, null, null),
                    "planner-1");
            wo2 = workOrderService.createWorkOrder(
                    TENANT_A,
                    new WorkOrderService.CreateWorkOrderCommand(
                            seededAssetId, WorkOrderType.CORRECTIVE, "Req 2 Issue", null, "MEDIUM", null, null, null),
                    "req-2");
        } finally {
            TenantContext.clear();
        }

        // Requester 1 only sees WO-1, gets 404 on WO-2
        mvc.perform(get("/api/v1/work-orders").with(TestAuth.as(TENANT_A, "req-1", Role.REQUESTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].title").value("Req 1 Issue"));
        mvc.perform(get("/api/v1/work-orders/{id}", wo2.id()).with(TestAuth.as(TENANT_A, "req-1", Role.REQUESTER)))
                .andExpect(status().isNotFound());

        // Tech-2 (unassigned) gets 403 trying to start WO-1; Tech-1 (assigned) succeeds!
        mvc.perform(post("/api/v1/work-orders/{id}/transitions", wo1.id())
                        .with(TestAuth.as(TENANT_A, "tech-2", Role.TECHNICIAN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"to":"IN_PROGRESS"}"""))
                .andExpect(status().isForbidden());

        mvc.perform(post("/api/v1/work-orders/{id}/transitions", wo1.id())
                        .with(TestAuth.as(TENANT_A, "tech-1", Role.TECHNICIAN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"to":"IN_PROGRESS"}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PROGRESS"));
    }
}
