package com.g1.cmms.tenancy;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Runs background jobs (PM scheduling, reporting, demo reset) with explicit per-tenant isolation,
 * clearing TenantContext strictly after each tenant iteration and isolating per-tenant failures (ADR-007/N1).
 */
@Service
public class TenantJobRunner {

    private static final Logger log = LoggerFactory.getLogger(TenantJobRunner.class);

    private final JdbcClient jdbc;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;

    public TenantJobRunner(JdbcClient jdbc, ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.jdbc = jdbc;
        this.meterRegistryProvider = meterRegistryProvider;
    }

    public List<UUID> listAllTenantIds() {
        return jdbc.sql("SELECT id FROM tenants ORDER BY created_at ASC")
                .query((rs, i) -> rs.getObject("id", UUID.class))
                .list();
    }

    public <T> T runAsTenant(UUID tenantId, String actor, Supplier<T> action) {
        TenantContext.set(tenantId, actor, Role.ADMIN);
        try {
            return action.get();
        } finally {
            TenantContext.clear();
        }
    }

    public void runForEachTenant(String actor, java.util.function.Consumer<UUID> task) {
        for (UUID tenantId : listAllTenantIds()) {
            try {
                runAsTenant(tenantId, actor, () -> {
                    task.accept(tenantId);
                    return null;
                });
            } catch (RuntimeException ex) {
                log.error("Scheduled job '{}' failed for tenant {}: {}", actor, tenantId, ex.getMessage(), ex);
                MeterRegistry registry = meterRegistryProvider.getIfAvailable();
                if (registry != null) {
                    registry.counter("g1.jobs.tenant.failures", "job", actor).increment();
                }
            }
        }
    }
}
