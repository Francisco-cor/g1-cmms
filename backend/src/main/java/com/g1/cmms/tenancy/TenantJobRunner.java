package com.g1.cmms.tenancy;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Runs background jobs (PM scheduling, reporting, demo reset) with explicit per-tenant isolation,
 * clearing TenantContext strictly after each tenant iteration (ADR-007 / F2).
 */
@Service
public class TenantJobRunner {

    private final JdbcClient jdbc;

    public TenantJobRunner(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
            runAsTenant(tenantId, actor, () -> {
                task.accept(tenantId);
                return null;
            });
        }
    }
}
