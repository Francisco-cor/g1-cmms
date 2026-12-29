package com.g1.cmms.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.PostgresTestBase;
import com.g1.cmms.inventory.internal.InventoryService;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderType;
import com.g1.cmms.workorders.internal.WorkOrderService;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * F1 Exit Criterion:
 * Two threads racing to reserve the last spare part must yield exactly 1 winner and 0 negative stock
 * across 1,000 consecutive runs against real PostgreSQL 17.
 */
@SpringBootTest
class InventoryConcurrencyTest extends PostgresTestBase {

    private static final int CONSECUTIVE_RUNS = 1_000;

    @Autowired
    InventoryService inventoryService;

    @Autowired
    WorkOrderService workOrderService;

    @Autowired
    JdbcClient jdbc;

    @Test
    void twoThreadsReservingLastUnitProducesExactlyOneWinnerAcross1000Runs() throws Exception {
        jdbc.sql("""
                TRUNCATE TABLE pm_occurrences, pm_plans, stock_movements, stock_levels,
                               stock_locations, parts, work_order_tasks, work_order_events,
                               work_orders, meter_readings, meters, assets, asset_models,
                               sites, failure_taxonomy, counters RESTART IDENTITY CASCADE
                """).update();

        UUID tenantId = TenantContext.DEFAULT_TENANT_ID;
        UUID assetId = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO assets (id, tenant_id, code, name, criticality, status) VALUES (:id, :t, 'CONC-1', 'Press', 'A', 'OPERATIONAL')")
                .param("id", assetId)
                .param("t", tenantId)
                .update();
        WorkOrderDto wo = workOrderService.createWorkOrder(
                tenantId,
                new WorkOrderService.CreateWorkOrderCommand(
                        assetId, WorkOrderType.CORRECTIVE, "Concurrency test WO", null, "HIGH", null, null, null),
                "tester");

        PartDto part = inventoryService.createPart(tenantId, "CONC-SEAL", "Critical O-Ring", "EA", 1);
        InventoryService.StockLocationDto loc = inventoryService.createLocation(tenantId, "Crib-A");
        inventoryService.receiveStock(tenantId, part.id(), loc.id(), 1, "tester");

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int run = 0; run < CONSECUTIVE_RUNS; run++) {
                // Reset balance to qty=1, reserved=0 before each race
                jdbc.sql("UPDATE stock_levels SET qty = 1, reserved = 0 WHERE part_id = :p AND location_id = :l")
                        .param("p", part.id())
                        .param("l", loc.id())
                        .update();

                CountDownLatch ready = new CountDownLatch(2);
                CountDownLatch go = new CountDownLatch(1);
                AtomicInteger winners = new AtomicInteger();
                AtomicInteger conflicts = new AtomicInteger();

                Runnable racer = () -> {
                    ready.countDown();
                    try {
                        go.await();
                        inventoryService.applyWorkOrderPartAction(
                                tenantId, wo.id(), part.id(), loc.id(), 1, PartAction.RESERVE, "racer");
                        winners.incrementAndGet();
                    } catch (DomainException.ConflictException ex) {
                        conflicts.incrementAndGet();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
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

                StockLevelDto level =
                        inventoryService.getLevel(tenantId, part.id(), loc.id()).orElseThrow();
                assertThat(level.qty()).isEqualTo(1);
                assertThat(level.reserved()).isEqualTo(1);
                assertThat(level.available()).isEqualTo(0);
            }
        }
    }
}
