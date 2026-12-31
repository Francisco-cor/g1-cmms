package com.g1.cmms.tenancy;

import com.g1.cmms.shared.DomainException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Enforces per-tenant monthly quotas from tenant_quotas (E2/F6/N1). */
@Service
public class QuotaEnforcementService {

    private final JdbcClient jdbc;

    public QuotaEnforcementService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public static final class QuotaExceededException extends DomainException {
        public QuotaExceededException(String message) {
            super(HttpStatus.TOO_MANY_REQUESTS, "Tenant Quota Exceeded", "quota-exceeded", message);
        }
    }

    @Transactional(readOnly = true)
    public void checkWorkOrderQuota(UUID tenantId) {
        Optional<Integer> maxOpt = jdbc.sql("SELECT max_work_orders_month FROM tenant_quotas WHERE tenant_id = :t")
                .param("t", tenantId)
                .query(Integer.class)
                .optional();
        if (maxOpt.isEmpty()) {
            return;
        }
        int limit = maxOpt.get();
        long current = jdbc.sql("""
                        SELECT COUNT(*) FROM work_orders
                        WHERE tenant_id = :t AND created_at >= date_trunc('month', now())
                        """).param("t", tenantId).query(Long.class).single();
        if (current >= limit) {
            throw new QuotaExceededException(
                    "Monthly work-order quota exceeded (" + current + "/" + limit + ") for tenant " + tenantId);
        }
    }

    @Transactional(readOnly = true)
    public void checkAiQuota(UUID tenantId) {
        Optional<Integer> maxOpt = jdbc.sql("SELECT max_ai_calls_month FROM tenant_quotas WHERE tenant_id = :t")
                .param("t", tenantId)
                .query(Integer.class)
                .optional();
        if (maxOpt.isEmpty()) {
            return;
        }
        int limit = maxOpt.get();
        long current = jdbc.sql("""
                        SELECT COALESCE(SUM(quantity), 0) FROM tenant_usage_events
                        WHERE tenant_id = :t AND metric = 'AI_SUGGESTION'
                          AND recorded_at >= date_trunc('month', now())
                        """).param("t", tenantId).query(Long.class).single();
        if (current >= limit) {
            throw new QuotaExceededException(
                    "Monthly AI suggestion quota exceeded (" + current + "/" + limit + ") for tenant " + tenantId);
        }
    }

    @Transactional(readOnly = true)
    public void checkStorageQuota(UUID tenantId, long additionalMb) {
        Optional<Integer> maxOpt = jdbc.sql("SELECT max_storage_mb FROM tenant_quotas WHERE tenant_id = :t")
                .param("t", tenantId)
                .query(Integer.class)
                .optional();
        if (maxOpt.isEmpty()) {
            return;
        }
        int limit = maxOpt.get();
        long current = jdbc.sql("""
                        SELECT COALESCE(SUM(quantity), 0) FROM tenant_usage_events
                        WHERE tenant_id = :t AND metric = 'STORAGE_MB'
                        """).param("t", tenantId).query(Long.class).single();
        if (current + additionalMb > limit) {
            throw new QuotaExceededException("Storage quota exceeded ("
                    + (current + additionalMb)
                    + "/"
                    + limit
                    + " MB) for tenant "
                    + tenantId);
        }
    }
}
