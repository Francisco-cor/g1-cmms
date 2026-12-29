package com.g1.cmms.tenancy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class AuditService {

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    public AuditService(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void record(
            UUID tenantId, String actor, String action, String entity, String entityId, Map<String, Object> diff) {
        String diffJson = objectMapper.writeValueAsString(diff);
        jdbc.sql("""
                        INSERT INTO audit_log (id, tenant_id, actor, action, entity, entity_id, at, diff)
                        VALUES (:id, :tenantId, :actor, :action, :entity, :entityId, :at, CAST(:diff AS jsonb))
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("actor", actor)
                .param("action", action)
                .param("entity", entity)
                .param("entityId", entityId)
                .param("at", Timestamp.from(Instant.now()))
                .param("diff", diffJson)
                .update();
    }
}
