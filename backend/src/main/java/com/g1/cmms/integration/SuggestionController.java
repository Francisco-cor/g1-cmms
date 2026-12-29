package com.g1.cmms.integration;

import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.QuotaEnforcementService;
import com.g1.cmms.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * G2 AI Companion Integration Contract:
 * G2 submits suggestions strictly via POST /api/v1/work-orders/{id}/suggestions (never writes G1 core tables).
 * Every suggestion starts as PENDING and requires explicit human ACCEPT or REJECT decision.
 */
@RestController
@RequestMapping("/api/v1")
public class SuggestionController {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private final QuotaEnforcementService quotaEnforcementService;

    public SuggestionController(
            JdbcClient jdbc, ObjectMapper objectMapper, QuotaEnforcementService quotaEnforcementService) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.quotaEnforcementService = quotaEnforcementService;
    }

    public record CreateSuggestionRequest(
            @NotBlank String source,
            @NotBlank String modelVersion,
            @NotNull Map<String, Object> payload) {}

    public enum Decision {
        ACCEPTED,
        REJECTED
    }

    public record DecisionRequest(@NotNull Decision decision) {}

    public record SuggestionDto(
            UUID id,
            UUID tenantId,
            UUID workOrderId,
            String source,
            String modelVersion,
            Map<String, Object> payload,
            String status,
            @Nullable String decidedBy,
            @Nullable Instant decidedAt,
            Instant createdAt) {}

    @PostMapping("/work-orders/{workOrderId}/suggestions")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('SERVICE_G2','ADMIN')")
    @Transactional
    public SuggestionDto submitSuggestion(
            @PathVariable UUID workOrderId, @Valid @RequestBody CreateSuggestionRequest req) {
        UUID tenantId = TenantContext.currentTenantId();
        quotaEnforcementService.checkAiQuota(tenantId);
        Integer woExists = jdbc.sql("SELECT COUNT(*) FROM work_orders WHERE tenant_id = :t AND id = :id")
                .param("t", tenantId)
                .param("id", workOrderId)
                .query(Integer.class)
                .single();
        if (woExists == 0) {
            throw new DomainException.NotFoundException("Work order not found: " + workOrderId);
        }

        UUID id = UUID.randomUUID();
        Instant now = Instant.now();
        String payloadJson = objectMapper.writeValueAsString(req.payload());
        jdbc.sql("""
                        INSERT INTO suggestions (id, tenant_id, work_order_id, source, model_version, payload, status, created_at)
                        VALUES (:id, :t, :woId, :source, :modelVer, CAST(:payload AS jsonb), 'PENDING', :at)
                        """)
                .param("id", id)
                .param("t", tenantId)
                .param("woId", workOrderId)
                .param("source", req.source().trim())
                .param("modelVer", req.modelVersion().trim())
                .param("payload", payloadJson)
                .param("at", Timestamp.from(now))
                .update();

        // Meter AI call usage for the tenant
        jdbc.sql("""
                        INSERT INTO tenant_usage_events (id, tenant_id, metric, quantity, recorded_at)
                        VALUES (:id, :t, 'AI_SUGGESTION', 1, :at)
                        """)
                .param("id", UUID.randomUUID())
                .param("t", tenantId)
                .param("at", Timestamp.from(now))
                .update();

        return findById(tenantId, id);
    }

    @GetMapping("/work-orders/{workOrderId}/suggestions")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    @Transactional(readOnly = true)
    public List<SuggestionDto> listForWorkOrder(@PathVariable UUID workOrderId) {
        UUID tenantId = TenantContext.currentTenantId();
        return jdbc.sql("""
                        SELECT id, tenant_id, work_order_id, source, model_version, payload::text AS payload_json,
                               status, decided_by, decided_at, created_at
                        FROM suggestions
                        WHERE tenant_id = :t AND work_order_id = :woId
                        ORDER BY created_at DESC
                        """)
                .param("t", tenantId)
                .param("woId", workOrderId)
                .query(this::mapSuggestion)
                .list();
    }

    @PostMapping("/suggestions/{id}/decision")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN')")
    @Transactional
    public SuggestionDto decide(@PathVariable UUID id, @Valid @RequestBody DecisionRequest req) {
        UUID tenantId = TenantContext.currentTenantId();
        SuggestionDto current = findById(tenantId, id);
        if (!"PENDING".equals(current.status())) {
            throw new DomainException.ConflictException("Suggestion already decided: " + current.status());
        }
        jdbc.sql("""
                        UPDATE suggestions
                        SET status = :status, decided_by = :actor, decided_at = :at
                        WHERE tenant_id = :t AND id = :id
                        """)
                .param("status", req.decision().name())
                .param("actor", TenantContext.currentActor())
                .param("at", Timestamp.from(Instant.now()))
                .param("t", tenantId)
                .param("id", id)
                .update();
        return findById(tenantId, id);
    }

    private SuggestionDto findById(UUID tenantId, UUID id) {
        return jdbc.sql("""
                        SELECT id, tenant_id, work_order_id, source, model_version, payload::text AS payload_json,
                               status, decided_by, decided_at, created_at
                        FROM suggestions
                        WHERE tenant_id = :t AND id = :id
                        """)
                .param("t", tenantId)
                .param("id", id)
                .query(this::mapSuggestion)
                .optional()
                .orElseThrow(() -> new DomainException.NotFoundException("Suggestion not found: " + id));
    }

    private SuggestionDto mapSuggestion(ResultSet rs, int i) throws SQLException {
        Timestamp decidedAt = rs.getTimestamp("decided_at");
        Map<String, Object> payload =
                objectMapper.readValue(rs.getString("payload_json"), new TypeReference<Map<String, Object>>() {});
        return new SuggestionDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getObject("work_order_id", UUID.class),
                rs.getString("source"),
                rs.getString("model_version"),
                payload,
                rs.getString("status"),
                rs.getString("decided_by"),
                decidedAt != null ? decidedAt.toInstant() : null,
                rs.getTimestamp("created_at").toInstant());
    }
}
