package com.g1.cmms.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.internal.AssetService;
import com.g1.cmms.inventory.internal.InventoryService;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class InventoryConcurrencyTest extends PostgresTestBase {

    private static final int CONSECUTIVE_RUNS = 1_000;

    @Autowired
    AssetService assetService;

    @Autowired
    InventoryService inventoryService;

    @Autowired
    WorkOrderService workOrderService;

    @Test
    void twoThreadsReservingLastUnitProducesExactlyOneWinnerAcross1000Runs() throws Exception {
        truncateDomainTablesAndSeedTenants();

        TenantContext.set(TENANT_A, "tester", Role.ADMIN);
        AssetDto asset;
        WorkOrderDto wo;
        PartDto part;
        InventoryService.StockLocationDto loc;
        try {
            asset = assetService.createAsset(
                    TENANT_A,
                    new AssetService.CreateAssetCommand(null, null, null, "CONC-1", "Press", null, "A", null));
            wo = workOrderService.createWorkOrder(
                    TENANT_A,
                    new WorkOrderService.CreateWorkOrderCommand(
                            asset.id(),
                            WorkOrderType.CORRECTIVE,
                            "Concurrency test WO",
                            null,
                            "HIGH",
                            null,
                            null,
                            null),
                    "tester");
            part = inventoryService.createPart(TENANT_A, "CONC-SEAL", "Critical O-Ring", "EA", 1);
            loc = inventoryService.createLocation(TENANT_A, "Crib-A");
            inventoryService.receiveStock(TENANT_A, part.id(), loc.id(), 1, "tester");
        } finally {
            TenantContext.clear();
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(2);
                Connection ownerConn = openOwnerConnection();
                PreparedStatement resetStmt = ownerConn.prepareStatement(
                        "UPDATE stock_levels SET qty = 1, reserved = 0 WHERE part_id = ? AND location_id = ?")) {
            for (int run = 0; run < CONSECUTIVE_RUNS; run++) {
                resetStmt.setObject(1, part.id());
                resetStmt.setObject(2, loc.id());
                resetStmt.executeUpdate();

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                AtomicInteger winners = new AtomicInteger();
                AtomicInteger conflicts = new AtomicInteger();

                Runnable racer = () -> {
                    TenantContext.set(TENANT_A, "racer", Role.ADMIN);
                    ready.countDown();
                    try {
                        go.await();
                        inventoryService.applyWorkOrderPartAction(
                                TENANT_A, wo.id(), part.id(), loc.id(), 1, PartAction.RESERVE, "racer");
                        winners.incrementAndGet();
                    } catch (DomainException.ConflictException ex) {
                        conflicts.incrementAndGet();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        TenantContext.clear();
                    }
                };

                Future<?> f1 = pool.submit(racer);
                Future<?> f2 = pool.submit(racer);
                ready.await();
                go.countDown();
                f1.get();
                f2.get();

                assertThat(winners.get()).as("Run %d winners", run).isEqualTo(1);
                assertThat(conflicts.get()).as("Run %d conflicts", run).isEqualTo(1);

                TenantContext.set(TENANT_A, "tester", Role.ADMIN);
                try {
                    StockLevelDto level = inventoryService
                            .getLevel(TENANT_A, part.id(), loc.id())
                            .orElseThrow();
                    assertThat(level.qty()).isEqualTo(1);
                    assertThat(level.reserved()).isEqualTo(1);
                    assertThat(level.available()).isEqualTo(0);
                } finally {
                    TenantContext.clear();
                }
            }
        }
    }
}
