package com.g1.cmms.integration;

import com.g1.cmms.inventory.PartBelowReorderPointEvent;
import com.g1.cmms.workorders.WorkOrderCompletedEvent;
import com.g1.cmms.workorders.WorkOrderCreatedEvent;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Transactional Outbox (F4):
 * Persists CloudEvents into outbox_events within the exact same database transaction as the domain mutation,
 * and relays PENDING events with FOR UPDATE SKIP LOCKED for at-least-once delivery to SNS -> SQS (G2).
 */
@Service
public class OutboxService {

    private static final Logger log = LoggerFactory.getLogger(OutboxService.class);

    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;
    private volatile OutboxPublisher publisher;

    public OutboxService(JdbcClient jdbc, ObjectMapper objectMapper) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.publisher = env -> log.debug("Outbox publish [{}] id={} tenant={}", env.type(), env.id(), env.tenantid());
    }

    public void setPublisher(OutboxPublisher publisher) {
        this.publisher = publisher;
    }

    @EventListener
    @Transactional
    public void onWorkOrderCreated(WorkOrderCreatedEvent e) {
        Map<String, Object> data = Map.of(
                "workOrderId", e.workOrderId().toString(),
                "number", e.number(),
                "assetId", e.assetId().toString(),
                "type", e.type().name(),
                "priority", e.priority());
        enqueue(
                e.eventId(),
                e.tenantId(),
                "com.g1.cmms.workorder.created",
                e.workOrderId().toString(),
                "1.0",
                e.occurredAt(),
                data);
    }

    @EventListener
    @Transactional
    public void onWorkOrderCompleted(WorkOrderCompletedEvent e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("workOrderId", e.workOrderId().toString());
        data.put("number", e.number());
        data.put("assetId", e.assetId().toString());
        data.put("failureModeId", e.failureModeId() != null ? e.failureModeId().toString() : null);
        data.put("downtimeMin", e.downtimeMin());
        enqueue(
                e.eventId(),
                e.tenantId(),
                "com.g1.cmms.workorder.completed",
                e.workOrderId().toString(),
                "1.0",
                e.completedAt(),
                data);
    }

    @EventListener
    @Transactional
    public void onPartBelowReorder(PartBelowReorderPointEvent e) {
        Map<String, Object> data = Map.of(
                "partId", e.partId().toString(),
                "sku", e.sku(),
                "remainingQty", e.remainingQty(),
                "reorderPoint", e.reorderPoint());
        enqueue(
                e.eventId(),
                e.tenantId(),
                "com.g1.cmms.inventory.below_reorder",
                e.partId().toString(),
                "1.0",
                e.occurredAt(),
                data);
    }

    @Transactional
    public void enqueue(
            UUID eventId,
            UUID tenantId,
            String eventType,
            String aggregateId,
            String schemaVersion,
            Instant occurredAt,
            Map<String, Object> data) {
        CloudEventEnvelope env = CloudEventEnvelope.of(eventId, tenantId, eventType, schemaVersion, occurredAt, data);
        String json = objectMapper.writeValueAsString(env);
        jdbc.sql("""
                        INSERT INTO outbox_events (id, tenant_id, event_type, aggregate_id, schema_version, payload, status, attempts, created_at)
                        VALUES (:id, :tenantId, :type, :aggId, :ver, CAST(:payload AS jsonb), 'PENDING', 0, :at)
                        """)
                .param("id", eventId)
                .param("tenantId", tenantId)
                .param("type", eventType)
                .param("aggId", aggregateId)
                .param("ver", schemaVersion)
                .param("payload", json)
                .param("at", Timestamp.from(occurredAt))
                .update();
    }

    private record PendingRow(UUID id, String payloadJson) {}

    /** Flushes pending events for the current tenant. If publisher throws, event stays PENDING for retry (0 lost). */
    @Transactional
    public int flushPendingForTenant(UUID tenantId, int batchSize) {
        List<PendingRow> rows = jdbc.sql("""
                        SELECT id, payload::text AS payload_json
                        FROM outbox_events
                        WHERE tenant_id = :tenantId AND status = 'PENDING'
                        ORDER BY created_at ASC
                        LIMIT :limit
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("tenantId", tenantId)
                .param("limit", batchSize)
                .query((rs, i) -> new PendingRow(rs.getObject("id", UUID.class), rs.getString("payload_json")))
                .list();

        int published = 0;
        for (PendingRow row : rows) {
            Map<String, Object> raw = objectMapper.readValue(row.payloadJson(), new TypeReference<>() {});
            @SuppressWarnings("unchecked")
            Map<String, Object> data = (Map<String, Object>) raw.getOrDefault("data", Map.of());
            CloudEventEnvelope env = new CloudEventEnvelope(
                    String.valueOf(raw.get("specversion")),
                    String.valueOf(raw.get("id")),
                    String.valueOf(raw.get("source")),
                    String.valueOf(raw.get("type")),
                    String.valueOf(raw.get("tenantid")),
                    String.valueOf(raw.get("dataschema")),
                    Instant.parse(String.valueOf(raw.get("time"))),
                    data);
            try {
                publisher.publish(env);
                jdbc.sql("""
                                UPDATE outbox_events
                                SET status = 'PUBLISHED', attempts = attempts + 1, published_at = :now
                                WHERE tenant_id = :tenantId AND id = :id
                                """)
                        .param("now", Timestamp.from(Instant.now()))
                        .param("tenantId", tenantId)
                        .param("id", row.id())
                        .update();
                published++;
            } catch (RuntimeException ex) {
                jdbc.sql("""
                                UPDATE outbox_events
                                SET attempts = attempts + 1
                                WHERE tenant_id = :tenantId AND id = :id
                                """).param("tenantId", tenantId).param("id", row.id()).update();
                log.warn("Outbox delivery failed for event {} (remains PENDING): {}", row.id(), ex.getMessage());
            }
        }
        return published;
    }

    @Transactional(readOnly = true)
    public long countByStatus(UUID tenantId, String status) {
        return jdbc.sql("SELECT COUNT(*) FROM outbox_events WHERE tenant_id = :t AND status = :s")
                .param("t", tenantId)
                .param("s", status)
                .query(Long.class)
                .single();
    }
}
