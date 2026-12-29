package com.g1.cmms;

import static org.assertj.core.api.Assertions.assertThat;

import com.g1.cmms.integration.OutboxService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import net.javacrumbs.shedlock.core.LockConfiguration;
import net.javacrumbs.shedlock.core.LockProvider;
import net.javacrumbs.shedlock.core.SimpleLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * E1 Distributed Concurrency Verification against real PostgreSQL 17:
 * 1. Outbox FOR UPDATE SKIP LOCKED: 4 concurrent workers publish 200 events with 0 duplicates.
 * 2. ShedLock JDBC: 4 concurrent workers racing for the same job lock yield exactly 1 lock holder.
 */
@SpringBootTest
class DistributedConcurrencyTest extends PostgresTestBase {

    @Autowired
    OutboxService outboxService;

    @Autowired
    LockProvider lockProvider;

    @BeforeEach
    void setup() {
        truncateDomainTablesAndSeedTenants();
        try (var c = openOwnerConnection();
                var st = c.createStatement()) {
            st.execute("TRUNCATE TABLE outbox_events, shedlock RESTART IDENTITY CASCADE");
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void fourConcurrentOutboxWorkersPublish200EventsWithZeroDuplicates() throws Exception {
        int totalEvents = 200;
        AtomicInteger totalDeliveries = new AtomicInteger();
        Set<String> uniqueEventIds = ConcurrentHashMap.newKeySet();

        outboxService.setPublisher(env -> {
            totalDeliveries.incrementAndGet();
            uniqueEventIds.add(env.id());
        });

        TenantContext.set(TENANT_A, "producer", Role.ADMIN);
        try {
            for (int i = 0; i < totalEvents; i++) {
                outboxService.enqueue(
                        UUID.randomUUID(),
                        TENANT_A,
                        "com.g1.cmms.workorder.created",
                        "wo-conc-" + i,
                        "1.0",
                        Instant.now(),
                        Map.of("seq", i));
            }
        } finally {
            TenantContext.clear();
        }

        int workers = 4;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(workers)) {
            Future<?>[] futures = new Future<?>[workers];
            for (int w = 0; w < workers; w++) {
                futures[w] = pool.submit(() -> {
                    TenantContext.set(TENANT_A, "outbox-worker", Role.ADMIN);
                    ready.countDown();
                    try {
                        go.await();
                        int drained;
                        do {
                            drained = outboxService.flushPendingForTenant(TENANT_A, 15);
                        } while (drained > 0);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    } finally {
                        TenantContext.clear();
                    }
                });
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        TenantContext.set(TENANT_A, "verifier", Role.ADMIN);
        assertThat(outboxService.countByStatus(TENANT_A, "PENDING")).isZero();
        assertThat(outboxService.countByStatus(TENANT_A, "PUBLISHED")).isEqualTo(totalEvents);
        assertThat(totalDeliveries.get()).isEqualTo(totalEvents);
        assertThat(uniqueEventIds).hasSize(totalEvents);
    }

    @Test
    void fourConcurrentShedLockContendersYieldExactlyOneWinner() throws Exception {
        int workers = 4;
        CountDownLatch ready = new CountDownLatch(workers);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger acquired = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(workers)) {
            Future<?>[] futures = new Future<?>[workers];
            for (int w = 0; w < workers; w++) {
                futures[w] = pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        var cfg = new LockConfiguration(
                                Instant.now(),
                                "pm_generator_concurrency_test",
                                Duration.ofSeconds(30),
                                Duration.ofSeconds(10));
                        var lockOpt = lockProvider.lock(cfg);
                        if (lockOpt.isPresent()) {
                            acquired.incrementAndGet();
                            SimpleLock lock = lockOpt.get();
                            // Hold briefly to ensure all contenders race while locked
                            Thread.sleep(50);
                            lock.unlock();
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }

        assertThat(acquired.get()).isEqualTo(1);
    }
}
