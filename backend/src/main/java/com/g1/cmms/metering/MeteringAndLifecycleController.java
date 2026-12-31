package com.g1.cmms.metering;

import com.g1.cmms.integration.OutboxService;
import com.g1.cmms.tenancy.IdempotencyService;
import com.g1.cmms.tenancy.TenancyTier;
import com.g1.cmms.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/**
 * F6 Senior SaaS Controls:
 * - Per-tenant metering, quotas, and unit-economics dashboard API
 * - Verifiable tenant deletion (DB purge + G2 TenantDeleted CloudEvent + SHA-256 compliance receipt)
 * - API v2 endpoint demonstrating side-by-side versioning with RFC 8594 Deprecation/Sunset headers on v1
 */
@RestController
@RequestMapping("/api")
public class MeteringAndLifecycleController {

    private final JdbcClient jdbc;
    private final TenantFeatureFlagService flagService;
    private final OutboxService outboxService;
    private final ObjectMapper objectMapper;

    public MeteringAndLifecycleController(
            JdbcClient jdbc,
            TenantFeatureFlagService flagService,
            OutboxService outboxService,
            ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.flagService = flagService;
        this.outboxService = outboxService;
        this.objectMapper = objectMapper;
    }

    public record TenantUsageSummary(
            UUID tenantId,
            long workOrdersThisMonth,
            long aiSuggestionsThisMonth,
            long storageMbUsed,
            int maxWorkOrdersMonth,
            int maxAiCallsMonth,
            double estimatedMonthlyUnitCostUsd,
            Map<String, Boolean> featureFlags) {}

    public record TenantPurgeReceipt(
            UUID receiptId,
            UUID purgedTenantId,
            String deletedBy,
            Instant deletedAt,
            Map<String, Integer> rowsDeletedByTable,
            String s3Prefix,
            String receiptSha256) {}

    @GetMapping("/v1/metering/usage")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    @Transactional(readOnly = true)
    public ResponseEntity<TenantUsageSummary> getUsageV1() {
        TenantUsageSummary summary = computeUsage(TenantContext.currentTenantId());
        // RFC 8594 Deprecation + Sunset policy guiding clients toward /api/v2/metering/usage
        return ResponseEntity.ok()
                .header("Deprecation", "true")
                .header("Sunset", "Wed, 31 Dec 2027 23:59:59 GMT")
                .header("Link", "</api/v2/metering/usage>; rel=\"successor-version\"")
                .body(summary);
    }

    @GetMapping("/v2/metering/usage")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    @Transactional(readOnly = true)
    public Map<String, Object> getUsageV2() {
        TenantUsageSummary summary = computeUsage(TenantContext.currentTenantId());
        return Map.of("apiVersion", "2.0", "usage", summary);
    }

    public record TenantQuotaDto(
            UUID tenantId, TenancyTier isolationTier, int maxWorkOrdersMonth, int maxStorageMb, int maxAiCallsMonth) {}

    public record UpdateQuotaRequest(
            @NotNull TenancyTier isolationTier,
            @Min(1) int maxWorkOrdersMonth,
            @Min(1) int maxStorageMb,
            @Min(0) int maxAiCallsMonth) {}

    @GetMapping("/v1/metering/quotas")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public TenantQuotaDto getQuotas() {
        UUID tenantId = TenantContext.currentTenantId();
        return jdbc.sql("""
                        SELECT tenant_id, isolation_tier, max_work_orders_month, max_storage_mb, max_ai_calls_month
                        FROM tenant_quotas
                        WHERE tenant_id = :t
                        """)
                .param("t", tenantId)
                .query((rs, i) -> new TenantQuotaDto(
                        rs.getObject("tenant_id", UUID.class),
                        TenancyTier.valueOf(rs.getString("isolation_tier")),
                        rs.getInt("max_work_orders_month"),
                        rs.getInt("max_storage_mb"),
                        rs.getInt("max_ai_calls_month")))
                .optional()
                .orElse(new TenantQuotaDto(tenantId, TenancyTier.POOL, 1000, 5120, 500));
    }

    @PutMapping("/v1/metering/quotas")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public TenantQuotaDto updateQuotas(@Valid @RequestBody UpdateQuotaRequest req) {
        UUID tenantId = TenantContext.currentTenantId();
        jdbc.sql("""
                        INSERT INTO tenant_quotas (tenant_id, isolation_tier, max_work_orders_month, max_storage_mb, max_ai_calls_month)
                        VALUES (:t, :tier, :wos, :mb, :ai)
                        ON CONFLICT (tenant_id) DO UPDATE
                        SET isolation_tier = EXCLUDED.isolation_tier,
                            max_work_orders_month = EXCLUDED.max_work_orders_month,
                            max_storage_mb = EXCLUDED.max_storage_mb,
                            max_ai_calls_month = EXCLUDED.max_ai_calls_month
                        """)
                .param("t", tenantId)
                .param("tier", req.isolationTier().name())
                .param("wos", req.maxWorkOrdersMonth())
                .param("mb", req.maxStorageMb())
                .param("ai", req.maxAiCallsMonth())
                .update();
        return getQuotas();
    }

    @DeleteMapping("/v1/tenant/purge")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public TenantPurgeReceipt purgeTenant() {
        UUID tenantId = TenantContext.currentTenantId();
        String actor = TenantContext.currentActor();
        Instant now = Instant.now();

        List<String> purgeOrder = List.of(
                "suggestions",
                "work_order_attachments",
                "pm_occurrences",
                "pm_plans",
                "stock_movements",
                "stock_levels",
                "stock_locations",
                "parts",
                "work_order_tasks",
                "work_order_events",
                "work_orders",
                "meter_readings",
                "meters",
                "assets",
                "asset_models",
                "sites",
                "failure_taxonomy",
                "counters",
                "idempotency_keys",
                "tenant_usage_events",
                "tenant_feature_flags",
                "tenant_quotas",
                "audit_log",
                "users");

        Map<String, Integer> deletedCounts = new LinkedHashMap<>();
        for (String table : purgeOrder) {
            int rows = jdbc.sql("DELETE FROM " + table + " WHERE tenant_id = :t")
                    .param("t", tenantId)
                    .update();
            deletedCounts.put(table, rows);
        }

        String s3Prefix = "tenants/" + tenantId + "/";
        outboxService.enqueue(
                UUID.randomUUID(),
                tenantId,
                "com.g1.cmms.tenant.deleted",
                tenantId.toString(),
                "1.0",
                now,
                Map.of("tenantId", tenantId.toString(), "s3Prefix", s3Prefix, "deletedBy", actor));

        String tablesJson = objectMapper.writeValueAsString(deletedCounts);
        String sha256 = IdempotencyService.sha256(tenantId + "|" + now + "|" + s3Prefix + "|" + tablesJson);
        UUID receiptId = UUID.randomUUID();

        jdbc.sql("""
                        INSERT INTO tenant_deletion_receipts (id, purged_tenant_id, deleted_by, deleted_at, tables_purged, s3_prefix, receipt_sha256)
                        VALUES (:id, :pt, :by, :at, CAST(:tbls AS jsonb), :s3, :sha)
                        """)
                .param("id", receiptId)
                .param("pt", tenantId)
                .param("by", actor)
                .param("at", Timestamp.from(now))
                .param("tbls", tablesJson)
                .param("s3", s3Prefix)
                .param("sha", sha256)
                .update();

        return new TenantPurgeReceipt(receiptId, tenantId, actor, now, deletedCounts, s3Prefix, sha256);
    }

    private TenantUsageSummary computeUsage(UUID tenantId) {
        long wos = jdbc.sql("""
                        SELECT COUNT(*) FROM work_orders
                        WHERE tenant_id = :t AND created_at >= date_trunc('month', now())
                        """).param("t", tenantId).query(Long.class).single();
        long aiCalls = jdbc.sql("""
                        SELECT COALESCE(SUM(quantity), 0) FROM tenant_usage_events
                        WHERE tenant_id = :t AND metric = 'AI_SUGGESTION' AND recorded_at >= date_trunc('month', now())
                        """).param("t", tenantId).query(Long.class).single();
        long storageMb = jdbc.sql("""
                        SELECT COALESCE(SUM(quantity), 0) FROM tenant_usage_events
                        WHERE tenant_id = :t AND metric = 'STORAGE_MB'
                        """).param("t", tenantId).query(Long.class).single();

        TenantQuotaDto quota = jdbc.sql("""
                        SELECT tenant_id, isolation_tier, max_work_orders_month, max_storage_mb, max_ai_calls_month
                        FROM tenant_quotas
                        WHERE tenant_id = :t
                        """)
                .param("t", tenantId)
                .query((rs, i) -> new TenantQuotaDto(
                        rs.getObject("tenant_id", UUID.class),
                        TenancyTier.valueOf(rs.getString("isolation_tier")),
                        rs.getInt("max_work_orders_month"),
                        rs.getInt("max_storage_mb"),
                        rs.getInt("max_ai_calls_month")))
                .optional()
                .orElse(new TenantQuotaDto(tenantId, TenancyTier.POOL, 1000, 5120, 500));

        // Amortized base share ($2.50/tenant @ 40 tenants on ~$100 AWS footprint) + variable usage
        double estCost =
                Math.round((2.50 + wos * 0.002 + aiCalls * 0.005 + (storageMb / 1024.0) * 0.023) * 100.0) / 100.0;

        Map<String, Boolean> flags = Map.of(
                "ai_suggestions_enabled", flagService.isEnabled(tenantId, "ai_suggestions_enabled", true),
                "offline_pwa_v2", flagService.isEnabled(tenantId, "offline_pwa_v2", true),
                "silo_routing_enabled", flagService.isEnabled(tenantId, "silo_routing_enabled", false));

        return new TenantUsageSummary(
                tenantId, wos, aiCalls, storageMb, quota.maxWorkOrdersMonth(), quota.maxAiCallsMonth(), estCost, flags);
    }
}
