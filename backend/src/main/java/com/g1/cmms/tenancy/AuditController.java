package com.g1.cmms.tenancy;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/audit-log")
public class AuditController {

    private final JdbcClient jdbc;

    public AuditController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record AuditLogEntryDto(
            UUID id,
            UUID tenantId,
            String actor,
            String action,
            String entity,
            String entityId,
            Instant at,
            String diffJson) {}

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<AuditLogEntryDto> list(@RequestParam(defaultValue = "50") int limit) {
        int safeLimit = Math.clamp(limit, 1, 200);
        UUID tenantId = TenantContext.currentTenantId();
        return jdbc.sql("""
                        SELECT id, tenant_id, actor, action, entity, entity_id, at, diff::text AS diff_json
                        FROM audit_log
                        WHERE tenant_id = :t
                        ORDER BY at DESC
                        LIMIT :lim
                        """)
                .param("t", tenantId)
                .param("lim", safeLimit)
                .query((rs, i) -> new AuditLogEntryDto(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getString("actor"),
                        rs.getString("action"),
                        rs.getString("entity"),
                        rs.getString("entity_id"),
                        rs.getTimestamp("at").toInstant(),
                        rs.getString("diff_json")))
                .list();
    }
}
