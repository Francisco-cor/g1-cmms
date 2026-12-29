package com.g1.cmms.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.inventory.PartAction;
import com.g1.cmms.inventory.PartDto;
import com.g1.cmms.inventory.internal.InventoryService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderStatus;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * E1 Real Contract Testing:
 * Validates serialized CloudEvent payloads persisted in PostgreSQL outbox_events
 * against versioned JSON Schema Draft 2020-12 files in contracts/events/*.v1.json.
 */
@SpringBootTest
class CloudEventContractTest extends PostgresTestBase {

    @Autowired
    AssetService assetService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    InventoryService inventoryService;

    @Autowired
    OutboxService outboxService;

    @Autowired
    JdbcClient jdbc;

    private final SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
        try (var c = openOwnerConnection();
                var st = c.createStatement()) {
            st.execute("TRUNCATE TABLE outbox_events RESTART IDENTITY CASCADE");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void allEmittedDomainEventsConformToVersionedJsonSchemas() throws Exception {
        TenantContext.set(TENANT_A, "contract-tester", Role.ADMIN);

        // 1. Trigger WorkOrderCreated & WorkOrderCompleted
        AssetDto asset = assetService.createAsset(
                TENANT_A, new AssetService.CreateAssetCommand(null, null, null, "CTR-01", "Press C1", null, "A", null));
        WorkOrderDto wo = workOrderService.createWorkOrder(
                TENANT_A,
                new WorkOrderService.CreateWorkOrderCommand(
                        asset.id(), WorkOrderType.CORRECTIVE, "Contract test WO", null, "HIGH", "tech-1", null, null),
                "contract-tester");
        workOrderService.transition(
                TENANT_A,
                wo.id(),
                new WorkOrderService.TransitionCommand(
                        WorkOrderStatus.APPROVED, null, null, null, null, null, null, null, null),
                "contract-tester");
        workOrderService.transition(
                TENANT_A,
                wo.id(),
                new WorkOrderService.TransitionCommand(
                        WorkOrderStatus.SCHEDULED, null, null, "tech-1", null, null, null, null, null),
                "contract-tester");
        workOrderService.transition(
                TENANT_A,
                wo.id(),
                new WorkOrderService.TransitionCommand(
                        WorkOrderStatus.IN_PROGRESS, null, null, null, null, null, null, null, null),
                "contract-tester");

        // 2. Trigger PartBelowReorderPoint
        PartDto part = inventoryService.createPart(TENANT_A, "CTR-BRG", "Bearing", "EA", 5);
        InventoryService.StockLocationDto loc = inventoryService.createLocation(TENANT_A, "Crib");
        inventoryService.receiveStock(TENANT_A, part.id(), loc.id(), 6, "contract-tester");
        workOrderService.applyPart(TENANT_A, wo.id(), part.id(), loc.id(), 2, PartAction.ISSUE, "contract-tester");

        workOrderService.transition(
                TENANT_A,
                wo.id(),
                new WorkOrderService.TransitionCommand(
                        WorkOrderStatus.COMPLETED, null, "Done", null, null, null, null, null, 20),
                "contract-tester");

        // 3. Enqueue TenantDeleted
        outboxService.enqueue(
                UUID.randomUUID(),
                TENANT_A,
                "com.g1.cmms.tenant.deleted",
                TENANT_A.toString(),
                "1.0",
                Instant.now(),
                Map.of(
                        "tenantId",
                        TENANT_A.toString(),
                        "s3Prefix",
                        "tenants/" + TENANT_A + "/",
                        "deletedBy",
                        "admin-a"));

        // Validate every single persisted outbox JSON payload against its real JSON Schema file
        Map<String, String> schemaFiles = Map.of(
                "com.g1.cmms.workorder.created", "workorder-created.v1.json",
                "com.g1.cmms.workorder.completed", "workorder-completed.v1.json",
                "com.g1.cmms.inventory.below_reorder", "inventory-below-reorder.v1.json",
                "com.g1.cmms.tenant.deleted", "tenant-deleted.v1.json");

        try (var ownerConn = openOwnerConnection()) {
            for (var entry : schemaFiles.entrySet()) {
                Path schemaPath = Path.of("..", "contracts", "events", entry.getValue())
                        .toAbsolutePath()
                        .normalize();
                Schema schema = registry.getSchema(Files.readString(schemaPath));

                try (var ps =
                        ownerConn.prepareStatement("SELECT payload::text FROM outbox_events WHERE event_type = ?")) {
                    ps.setString(1, entry.getKey());
                    try (var rs = ps.executeQuery()) {
                        assertThat(rs.next())
                                .as("Expected at least one persisted event of type %s", entry.getKey())
                                .isTrue();
                        String payloadJson = rs.getString(1);
                        List<Error> errors = schema.validate(payloadJson, InputFormat.JSON);
                        assertThat(errors)
                                .as("Schema validation errors for %s: %s", entry.getKey(), errors)
                                .isEmpty();
                    }
                }
            }
        }
    }
}
