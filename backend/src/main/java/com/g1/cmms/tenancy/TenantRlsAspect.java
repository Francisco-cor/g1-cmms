package com.g1.cmms.tenancy;

import java.util.UUID;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Binds PostgreSQL transaction-local app.tenant_id (SET LOCAL equivalent via set_config(..., true))
 * immediately after Spring opens a database transaction (ADR-007).
 * Order(10) runs inside @EnableTransactionManagement(order = 0).
 */
@Aspect
@Component
@Order(10)
public class TenantRlsAspect {

    private final JdbcClient jdbc;

    public TenantRlsAspect(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Before("@annotation(org.springframework.transaction.annotation.Transactional) || "
            + "@within(org.springframework.transaction.annotation.Transactional)")
    public void bindTenantToTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return;
        }
        UUID tenantId = TenantContext.currentTenantIdOrNull();
        if (tenantId != null) {
            jdbc.sql("SELECT set_config('app.tenant_id', :tenantId, true)")
                    .param("tenantId", tenantId.toString())
                    .query(String.class)
                    .single();
        }
    }
}
