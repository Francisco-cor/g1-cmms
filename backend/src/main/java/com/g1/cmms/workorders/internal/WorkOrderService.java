package com.g1.cmms.workorders.internal;

import com.g1.cmms.assets.AssetFacade;
import com.g1.cmms.inventory.InventoryFacade;
import com.g1.cmms.inventory.PartAction;
import com.g1.cmms.inventory.StockLevelDto;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.AuditService;
import com.g1.cmms.tenancy.CounterService;
import com.g1.cmms.tenancy.QuotaEnforcementService;
import com.g1.cmms.tenancy.Role;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.HoldReason;
import com.g1.cmms.workorders.WorkOrderAttachmentDto;
import com.g1.cmms.workorders.WorkOrderCompletedEvent;
import com.g1.cmms.workorders.WorkOrderCreatedEvent;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderEventDto;
import com.g1.cmms.workorders.WorkOrderFacade;
import com.g1.cmms.workorders.WorkOrderStateMachine;
import com.g1.cmms.workorders.WorkOrderStatus;
import com.g1.cmms.workorders.WorkOrderTaskDto;
import com.g1.cmms.workorders.WorkOrderType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkOrderService implements WorkOrderFacade {

    private static final long MAX_ATTACHMENT_BYTES = 10L * 1024L * 1024L;
    private static final List<String> ALLOWED_CONTENT_TYPES = List.of("image/jpeg", "image/png", "application/pdf");
    private static final List<String> ALLOWED_PRIORITIES = List.of("LOW", "MEDIUM", "HIGH", "CRITICAL");

    private final JdbcClient jdbc;
    private final AssetFacade assetFacade;
    private final InventoryFacade inventoryFacade;
    private final CounterService counterService;
    private final AuditService auditService;
    private final QuotaEnforcementService quotaEnforcementService;
    private final ApplicationEventPublisher events;

    public WorkOrderService(
            JdbcClient jdbc,
            AssetFacade assetFacade,
            InventoryFacade inventoryFacade,
            CounterService counterService,
            AuditService auditService,
            QuotaEnforcementService quotaEnforcementService,
            ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.assetFacade = assetFacade;
        this.inventoryFacade = inventoryFacade;
        this.counterService = counterService;
        this.auditService = auditService;
        this.quotaEnforcementService = quotaEnforcementService;
        this.events = events;
    }

    public record CreateWorkOrderCommand(
            UUID assetId,
            WorkOrderType type,
            String title,
            @Nullable String description,
            @Nullable String priority,
            @Nullable String assignedTo,
            @Nullable Instant dueAt,
            @Nullable List<String> taskDescriptions) {}

    public record TransitionCommand(
            WorkOrderStatus to,
            @Nullable HoldReason holdReason,
            @Nullable String note,
            @Nullable String assignedTo,
            @Nullable UUID failureModeId,
            @Nullable UUID causeId,
            @Nullable UUID mechanismId,
            @Nullable UUID remedyId,
            @Nullable Integer downtimeMin) {}

    public record TaxonomyItemDto(UUID id, UUID tenantId, String category, String code, String name) {}

    @Transactional
    public WorkOrderDto createWorkOrder(UUID tenantId, CreateWorkOrderCommand cmd, String actor) {
        quotaEnforcementService.checkWorkOrderQuota(tenantId);
        if (!assetFacade.existsForTenant(tenantId, cmd.assetId())) {
            throw new DomainException.NotFoundException("Asset not found: " + cmd.assetId());
        }
        UUID id = UUID.randomUUID();
        String number = counterService.nextWorkOrderNumber(tenantId);
        String priority = cmd.priority() != null && !cmd.priority().isBlank()
                ? cmd.priority().trim().toUpperCase(Locale.ROOT)
                : "MEDIUM";
        if (!ALLOWED_PRIORITIES.contains(priority)) {
            throw new DomainException.BadRequestException(
                    "Invalid priority: " + priority + " (allowed: LOW, MEDIUM, HIGH, CRITICAL)");
        }
        Instant now = Instant.now();

        jdbc.sql("""
                        INSERT INTO work_orders (
                            id, tenant_id, number, asset_id, type, title, description,
                            priority, status, requested_by, assigned_to, due_at, downtime_min, created_at, version
                        )
                        VALUES (
                            :id, :tenantId, :number, :assetId, :type, :title, :description,
                            :priority, :status, :requestedBy, :assignedTo, :dueAt, 0, :createdAt, 0
                        )
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("number", number)
                .param("assetId", cmd.assetId())
                .param("type", cmd.type().name())
                .param("title", cmd.title().trim())
                .param("description", cmd.description())
                .param("priority", priority)
                .param("status", WorkOrderStatus.REQUESTED.name())
                .param("requestedBy", actor)
                .param("assignedTo", cmd.assignedTo())
                .param("dueAt", cmd.dueAt() != null ? Timestamp.from(cmd.dueAt()) : null)
                .param("createdAt", Timestamp.from(now))
                .update();

        appendEvent(tenantId, id, null, WorkOrderStatus.REQUESTED, actor, now, "Work order created");

        if (cmd.taskDescriptions() != null) {
            int seq = 1;
            for (String desc : cmd.taskDescriptions()) {
                jdbc.sql("""
                                INSERT INTO work_order_tasks (id, tenant_id, work_order_id, seq, description, done)
                                VALUES (:id, :tenantId, :woId, :seq, :desc, false)
                                """)
                        .param("id", UUID.randomUUID())
                        .param("tenantId", tenantId)
                        .param("woId", id)
                        .param("seq", seq++)
                        .param("desc", desc)
                        .update();
            }
        }

        events.publishEvent(new WorkOrderCreatedEvent(
                UUID.randomUUID(), tenantId, id, number, cmd.assetId(), cmd.type(), priority, now));
        return findById(tenantId, id).orElseThrow();
    }

    @Transactional
    @Override
    public WorkOrderDto createPreventiveWorkOrder(
            UUID tenantId,
            UUID assetId,
            String title,
            @Nullable String description,
            Instant dueAt,
            List<String> taskDescriptions,
            String actor) {
        return createWorkOrder(
                tenantId,
                new CreateWorkOrderCommand(
                        assetId, WorkOrderType.PREVENTIVE, title, description, "MEDIUM", null, dueAt, taskDescriptions),
                actor);
    }

    @Transactional(readOnly = true)
    public List<WorkOrderDto> listWorkOrders(UUID tenantId, @Nullable WorkOrderStatus status, @Nullable UUID assetId) {
        StringBuilder sql = new StringBuilder("""
                SELECT id, tenant_id, number, asset_id, type, title, description, priority, status, hold_reason,
                       requested_by, assigned_to, due_at, started_at, completed_at, closed_at,
                       failure_mode_id, cause_id, mechanism_id, remedy_id, downtime_min, created_at, version
                FROM work_orders
                WHERE tenant_id = :tenantId
                """);
        boolean requesterOnly = TenantContext.currentRole() == Role.REQUESTER;
        if (requesterOnly) {
            sql.append(" AND requested_by = :requestedBy");
        }
        if (status != null) {
            sql.append(" AND status = :status");
        }
        if (assetId != null) {
            sql.append(" AND asset_id = :assetId");
        }
        sql.append(" ORDER BY created_at DESC LIMIT 200");

        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString()).param("tenantId", tenantId);
        if (requesterOnly) {
            spec = spec.param("requestedBy", TenantContext.currentActor());
        }
        if (status != null) {
            spec = spec.param("status", status.name());
        }
        if (assetId != null) {
            spec = spec.param("assetId", assetId);
        }
        return spec.query(this::mapWorkOrder).list();
    }

    @Transactional(readOnly = true)
    public Optional<WorkOrderDto> findById(UUID tenantId, UUID id) {
        Optional<WorkOrderDto> wo = jdbc.sql("""
                        SELECT id, tenant_id, number, asset_id, type, title, description, priority, status, hold_reason,
                               requested_by, assigned_to, due_at, started_at, completed_at, closed_at,
                               failure_mode_id, cause_id, mechanism_id, remedy_id, downtime_min, created_at, version
                        FROM work_orders
                        WHERE tenant_id = :tenantId AND id = :id
                        """)
                .param("tenantId", tenantId)
                .param("id", id)
                .query(this::mapWorkOrder)
                .optional();
        if (wo.isPresent()
                && TenantContext.currentRole() == Role.REQUESTER
                && !TenantContext.currentActor().equals(wo.get().requestedBy())) {
            return Optional.empty();
        }
        return wo;
    }

    @Transactional
    public WorkOrderDto transition(UUID tenantId, UUID id, TransitionCommand cmd, String actor) {
        WorkOrderDto current = findById(tenantId, id)
                .orElseThrow(() -> new DomainException.NotFoundException("Work order not found: " + id));

        if (TenantContext.currentRole() == Role.TECHNICIAN) {
            if (!actor.equals(current.assignedTo())) {
                throw new DomainException.ForbiddenException(
                        "Technicians may only transition work orders assigned to them");
            }
            if (cmd.to() == WorkOrderStatus.APPROVED || cmd.to() == WorkOrderStatus.CLOSED) {
                throw new DomainException.ForbiddenException("Technicians cannot approve or close work orders");
            }
        }

        WorkOrderStateMachine.validateTransition(current.status(), cmd.to(), cmd.holdReason());

        Instant now = Instant.now();
        Instant startedAt = current.startedAt();
        if (cmd.to() == WorkOrderStatus.IN_PROGRESS && startedAt == null) {
            startedAt = now;
        }
        Instant completedAt = current.completedAt();
        if (cmd.to() == WorkOrderStatus.COMPLETED) {
            completedAt = now;
        }
        Instant closedAt = current.closedAt();
        if (cmd.to() == WorkOrderStatus.CLOSED) {
            if (completedAt == null) {
                throw new DomainException.ConflictException("Cannot close work order without completedAt timestamp");
            }
            closedAt = now;
        }

        HoldReason nextHoldReason = cmd.to() == WorkOrderStatus.ON_HOLD ? cmd.holdReason() : null;
        String assignedTo = cmd.assignedTo() != null ? cmd.assignedTo() : current.assignedTo();
        UUID failureModeId = cmd.failureModeId() != null ? cmd.failureModeId() : current.failureModeId();
        UUID causeId = cmd.causeId() != null ? cmd.causeId() : current.causeId();
        UUID mechanismId = cmd.mechanismId() != null ? cmd.mechanismId() : current.mechanismId();
        UUID remedyId = cmd.remedyId() != null ? cmd.remedyId() : current.remedyId();
        int downtimeMin = cmd.downtimeMin() != null ? cmd.downtimeMin() : current.downtimeMin();
        if (downtimeMin < 0) {
            throw new DomainException.BadRequestException("downtimeMin must be >= 0");
        }

        int updated = jdbc.sql("""
                        UPDATE work_orders
                        SET status = :status,
                            hold_reason = :holdReason,
                            assigned_to = :assignedTo,
                            started_at = :startedAt,
                            completed_at = :completedAt,
                            closed_at = :closedAt,
                            failure_mode_id = :failureModeId,
                            cause_id = :causeId,
                            mechanism_id = :mechanismId,
                            remedy_id = :remedyId,
                            downtime_min = :downtimeMin,
                            version = version + 1
                        WHERE tenant_id = :tenantId AND id = :id AND version = :version
                        """)
                .param("status", cmd.to().name())
                .param("holdReason", nextHoldReason != null ? nextHoldReason.name() : null)
                .param("assignedTo", assignedTo)
                .param("startedAt", startedAt != null ? Timestamp.from(startedAt) : null)
                .param("completedAt", completedAt != null ? Timestamp.from(completedAt) : null)
                .param("closedAt", closedAt != null ? Timestamp.from(closedAt) : null)
                .param("failureModeId", failureModeId)
                .param("causeId", causeId)
                .param("mechanismId", mechanismId)
                .param("remedyId", remedyId)
                .param("downtimeMin", downtimeMin)
                .param("tenantId", tenantId)
                .param("id", id)
                .param("version", current.version())
                .update();

        if (updated == 0) {
            throw new DomainException.ConflictException("Concurrent modification on work order " + id);
        }

        appendEvent(tenantId, id, current.status(), cmd.to(), actor, now, cmd.note());
        auditService.record(
                tenantId,
                actor,
                "TRANSITION",
                "work_order",
                id.toString(),
                Map.of("from", current.status().name(), "to", cmd.to().name()));

        WorkOrderDto next = findById(tenantId, id).orElseThrow();
        if (cmd.to() == WorkOrderStatus.COMPLETED) {
            events.publishEvent(new WorkOrderCompletedEvent(
                    UUID.randomUUID(),
                    tenantId,
                    next.id(),
                    next.number(),
                    next.assetId(),
                    next.failureModeId(),
                    next.downtimeMin(),
                    now));
        }
        return next;
    }

    @Transactional
    public StockLevelDto applyPart(
            UUID tenantId, UUID workOrderId, UUID partId, UUID locationId, int qty, PartAction action, String actor) {
        WorkOrderDto wo = findById(tenantId, workOrderId)
                .orElseThrow(() -> new DomainException.NotFoundException("Work order not found: " + workOrderId));
        if (TenantContext.currentRole() == Role.TECHNICIAN && !actor.equals(wo.assignedTo())) {
            throw new DomainException.ForbiddenException("Technicians may only manage parts on assigned work orders");
        }
        if (wo.status() == WorkOrderStatus.CLOSED || wo.status() == WorkOrderStatus.CANCELLED) {
            throw new DomainException.ConflictException("Cannot modify parts on " + wo.status() + " work order");
        }
        return inventoryFacade.applyWorkOrderPartAction(tenantId, workOrderId, partId, locationId, qty, action, actor);
    }

    @Transactional(readOnly = true)
    public List<WorkOrderEventDto> listEvents(UUID tenantId, UUID workOrderId) {
        if (findById(tenantId, workOrderId).isEmpty()) {
            throw new DomainException.NotFoundException("Work order not found: " + workOrderId);
        }
        return jdbc.sql("""
                        SELECT id, tenant_id, work_order_id, from_status, to_status, actor, at, note
                        FROM work_order_events
                        WHERE tenant_id = :tenantId AND work_order_id = :woId
                        ORDER BY at ASC
                        """)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .query((rs, i) -> {
                    String from = rs.getString("from_status");
                    return new WorkOrderEventDto(
                            rs.getObject("id", UUID.class),
                            rs.getObject("tenant_id", UUID.class),
                            rs.getObject("work_order_id", UUID.class),
                            from != null ? WorkOrderStatus.valueOf(from) : null,
                            WorkOrderStatus.valueOf(rs.getString("to_status")),
                            rs.getString("actor"),
                            rs.getTimestamp("at").toInstant(),
                            rs.getString("note"));
                })
                .list();
    }

    @Transactional
    public TaxonomyItemDto createTaxonomyItem(UUID tenantId, String category, String code, String name) {
        String cat = category.toUpperCase(Locale.ROOT);
        if (!List.of("MODE", "CAUSE", "MECHANISM", "REMEDY").contains(cat)) {
            throw new DomainException.BadRequestException("Category must be MODE, CAUSE, MECHANISM, or REMEDY");
        }
        UUID id = UUID.randomUUID();
        try {
            jdbc.sql("""
                    INSERT INTO failure_taxonomy (id, tenant_id, category, code, name)
                    VALUES (:id, :tenantId, :category, :code, :name)
                    """)
                    .param("id", id)
                    .param("tenantId", tenantId)
                    .param("category", cat)
                    .param("code", code.trim().toUpperCase(Locale.ROOT))
                    .param("name", name.trim())
                    .update();
        } catch (DataIntegrityViolationException ex) {
            throw new DomainException.ConflictException("Taxonomy code already exists: " + code);
        }
        return new TaxonomyItemDto(id, tenantId, cat, code.trim().toUpperCase(Locale.ROOT), name.trim());
    }

    @Transactional(readOnly = true)
    public List<TaxonomyItemDto> listTaxonomy(UUID tenantId, @Nullable String category) {
        if (category != null && !category.isBlank()) {
            return jdbc.sql("""
                            SELECT id, tenant_id, category, code, name
                            FROM failure_taxonomy
                            WHERE tenant_id = :tenantId AND category = :cat
                            ORDER BY code
                            """)
                    .param("tenantId", tenantId)
                    .param("cat", category.toUpperCase(Locale.ROOT))
                    .query(this::mapTaxonomy)
                    .list();
        }
        return jdbc.sql("""
                        SELECT id, tenant_id, category, code, name
                        FROM failure_taxonomy
                        WHERE tenant_id = :tenantId
                        ORDER BY category, code
                        """)
                .param("tenantId", tenantId)
                .query(this::mapTaxonomy)
                .list();
    }

    @Transactional
    public WorkOrderDto patchWorkOrder(
            UUID tenantId,
            UUID id,
            @Nullable String priority,
            @Nullable String assignedTo,
            @Nullable Instant dueAt,
            @Nullable Long expectedVersion,
            String actor) {
        WorkOrderDto current = findById(tenantId, id)
                .orElseThrow(() -> new DomainException.NotFoundException("Work order not found: " + id));
        if (current.status() == WorkOrderStatus.CLOSED || current.status() == WorkOrderStatus.CANCELLED) {
            throw new DomainException.ConflictException("Cannot edit " + current.status() + " work order");
        }
        if (expectedVersion != null && current.version() != expectedVersion) {
            throw new DomainException.PreconditionFailedException(
                    "ETag mismatch: expected version " + expectedVersion + ", actual " + current.version());
        }
        String nextPriority =
                priority != null && !priority.isBlank() ? priority.trim().toUpperCase(Locale.ROOT) : current.priority();
        if (!ALLOWED_PRIORITIES.contains(nextPriority)) {
            throw new DomainException.BadRequestException(
                    "Invalid priority: " + nextPriority + " (allowed: LOW, MEDIUM, HIGH, CRITICAL)");
        }
        String nextAssigned = assignedTo != null ? assignedTo.trim() : current.assignedTo();
        Instant nextDue = dueAt != null ? dueAt : current.dueAt();

        int updated = jdbc.sql("""
                        UPDATE work_orders
                        SET priority = :priority, assigned_to = :assignedTo, due_at = :dueAt, version = version + 1
                        WHERE tenant_id = :tenantId AND id = :id AND version = :version
                        """)
                .param("priority", nextPriority)
                .param("assignedTo", nextAssigned)
                .param("dueAt", nextDue != null ? Timestamp.from(nextDue) : null)
                .param("tenantId", tenantId)
                .param("id", id)
                .param("version", current.version())
                .update();
        if (updated == 0) {
            throw new DomainException.PreconditionFailedException(
                    "Concurrent modification detected for work order " + id);
        }
        auditService.record(
                tenantId,
                actor,
                "PATCH",
                "work_order",
                id.toString(),
                Map.of("priority", nextPriority, "assignedTo", nextAssigned != null ? nextAssigned : ""));
        return findById(tenantId, id).orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<WorkOrderTaskDto> listTasks(UUID tenantId, UUID workOrderId) {
        if (findById(tenantId, workOrderId).isEmpty()) {
            throw new DomainException.NotFoundException("Work order not found: " + workOrderId);
        }
        return jdbc.sql("""
                        SELECT id, work_order_id, seq, description, done, done_by, done_at
                        FROM work_order_tasks
                        WHERE tenant_id = :tenantId AND work_order_id = :woId
                        ORDER BY seq ASC
                        """)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .query(this::mapTask)
                .list();
    }

    @Transactional
    public WorkOrderTaskDto addTask(UUID tenantId, UUID workOrderId, String description) {
        if (findById(tenantId, workOrderId).isEmpty()) {
            throw new DomainException.NotFoundException("Work order not found: " + workOrderId);
        }
        int nextSeq = jdbc.sql("""
                        SELECT COALESCE(MAX(seq), 0) + 1
                        FROM work_order_tasks
                        WHERE tenant_id = :tenantId AND work_order_id = :woId
                        """)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .query(Integer.class)
                .single();
        UUID taskId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO work_order_tasks (id, tenant_id, work_order_id, seq, description, done)
                        VALUES (:id, :tenantId, :woId, :seq, :desc, false)
                        """)
                .param("id", taskId)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .param("seq", nextSeq)
                .param("desc", description.trim())
                .update();
        return new WorkOrderTaskDto(taskId, workOrderId, nextSeq, description.trim(), false, null, null);
    }

    @Transactional
    public WorkOrderTaskDto toggleTask(UUID tenantId, UUID workOrderId, UUID taskId, boolean done, String actor) {
        WorkOrderDto wo = findById(tenantId, workOrderId)
                .orElseThrow(() -> new DomainException.NotFoundException("Work order not found: " + workOrderId));
        if (TenantContext.currentRole() == Role.TECHNICIAN && !actor.equals(wo.assignedTo())) {
            throw new DomainException.ForbiddenException("Technicians may only update tasks on assigned work orders");
        }
        Instant now = done ? Instant.now() : null;
        int updated = jdbc.sql("""
                        UPDATE work_order_tasks
                        SET done = :done, done_by = :doneBy, done_at = :doneAt
                        WHERE tenant_id = :tenantId AND work_order_id = :woId AND id = :taskId
                        """)
                .param("done", done)
                .param("doneBy", done ? actor : null)
                .param("doneAt", now != null ? Timestamp.from(now) : null)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .param("taskId", taskId)
                .update();
        if (updated == 0) {
            throw new DomainException.NotFoundException("Task not found: " + taskId);
        }
        return jdbc.sql("""
                        SELECT id, work_order_id, seq, description, done, done_by, done_at
                        FROM work_order_tasks
                        WHERE tenant_id = :tenantId AND id = :taskId
                        """)
                .param("tenantId", tenantId)
                .param("taskId", taskId)
                .query(this::mapTask)
                .single();
    }

    @Transactional
    public WorkOrderAttachmentDto presignAttachment(
            UUID tenantId, UUID workOrderId, String fileName, String contentType, long sizeBytes, String actor) {
        WorkOrderDto wo = findById(tenantId, workOrderId)
                .orElseThrow(() -> new DomainException.NotFoundException("Work order not found: " + workOrderId));
        if (TenantContext.currentRole() == Role.TECHNICIAN && !actor.equals(wo.assignedTo())) {
            throw new DomainException.ForbiddenException(
                    "Technicians may only upload attachments to assigned work orders");
        }
        if (wo.status() == WorkOrderStatus.CLOSED || wo.status() == WorkOrderStatus.CANCELLED) {
            throw new DomainException.ConflictException("Cannot attach files to " + wo.status() + " work order");
        }
        String normalizedMime = contentType.trim().toLowerCase(Locale.ROOT);
        if (!ALLOWED_CONTENT_TYPES.contains(normalizedMime)) {
            throw new DomainException.BadRequestException(
                    "Unsupported attachment content type: " + contentType + " (allowed: JPEG, PNG, PDF)");
        }
        if (sizeBytes <= 0 || sizeBytes > MAX_ATTACHMENT_BYTES) {
            throw new DomainException.BadRequestException("Attachment size must be between 1 byte and 10 MB");
        }
        long mbRoundedUp = Math.max(1L, (sizeBytes + (1024L * 1024L) - 1L) / (1024L * 1024L));
        quotaEnforcementService.checkStorageQuota(tenantId, mbRoundedUp);

        String safeName = fileName.trim().replaceAll("[^a-zA-Z0-9._-]", "_");
        UUID id = UUID.randomUUID();
        String s3Key = "tenants/" + tenantId + "/work-orders/" + workOrderId + "/" + id + "-" + safeName;
        Instant now = Instant.now();

        jdbc.sql("""
                        INSERT INTO work_order_attachments (
                            id, tenant_id, work_order_id, file_name, content_type, size_bytes, s3_key, uploaded_by, created_at
                        )
                        VALUES (:id, :tenantId, :woId, :fileName, :mime, :size, :s3Key, :by, :at)
                        """)
                .param("id", id)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .param("fileName", safeName)
                .param("mime", normalizedMime)
                .param("size", sizeBytes)
                .param("s3Key", s3Key)
                .param("by", actor)
                .param("at", Timestamp.from(now))
                .update();

        jdbc.sql("""
                        INSERT INTO tenant_usage_events (id, tenant_id, metric, quantity, recorded_at)
                        VALUES (:id, :tenantId, 'STORAGE_MB', :qty, :at)
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("qty", mbRoundedUp)
                .param("at", Timestamp.from(now))
                .update();

        String presignedUrl =
                "https://g1-cmms-attachments.s3.amazonaws.com/" + s3Key + "?X-Amz-Expires=900&X-Amz-SignedHeaders=host";
        return new WorkOrderAttachmentDto(
                id, workOrderId, safeName, normalizedMime, sizeBytes, s3Key, presignedUrl, actor, now);
    }

    @Transactional(readOnly = true)
    public List<WorkOrderAttachmentDto> listAttachments(UUID tenantId, UUID workOrderId) {
        if (findById(tenantId, workOrderId).isEmpty()) {
            throw new DomainException.NotFoundException("Work order not found: " + workOrderId);
        }
        return jdbc.sql("""
                        SELECT id, work_order_id, file_name, content_type, size_bytes, s3_key, uploaded_by, created_at
                        FROM work_order_attachments
                        WHERE tenant_id = :tenantId AND work_order_id = :woId
                        ORDER BY created_at DESC
                        """)
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .query((rs, i) -> {
                    String s3Key = rs.getString("s3_key");
                    return new WorkOrderAttachmentDto(
                            rs.getObject("id", UUID.class),
                            rs.getObject("work_order_id", UUID.class),
                            rs.getString("file_name"),
                            rs.getString("content_type"),
                            rs.getLong("size_bytes"),
                            s3Key,
                            "https://g1-cmms-attachments.s3.amazonaws.com/" + s3Key + "?X-Amz-Expires=900",
                            rs.getString("uploaded_by"),
                            rs.getTimestamp("created_at").toInstant());
                })
                .list();
    }

    private WorkOrderTaskDto mapTask(ResultSet rs, int i) throws SQLException {
        Timestamp doneAt = rs.getTimestamp("done_at");
        return new WorkOrderTaskDto(
                rs.getObject("id", UUID.class),
                rs.getObject("work_order_id", UUID.class),
                rs.getInt("seq"),
                rs.getString("description"),
                rs.getBoolean("done"),
                rs.getString("done_by"),
                doneAt != null ? doneAt.toInstant() : null);
    }

    private void appendEvent(
            UUID tenantId,
            UUID workOrderId,
            @Nullable WorkOrderStatus from,
            WorkOrderStatus to,
            String actor,
            Instant at,
            @Nullable String note) {
        jdbc.sql("""
                        INSERT INTO work_order_events (id, tenant_id, work_order_id, from_status, to_status, actor, at, note)
                        VALUES (:id, :tenantId, :woId, :fromStatus, :toStatus, :actor, :at, :note)
                        """)
                .param("id", UUID.randomUUID())
                .param("tenantId", tenantId)
                .param("woId", workOrderId)
                .param("fromStatus", from != null ? from.name() : null)
                .param("toStatus", to.name())
                .param("actor", actor)
                .param("at", Timestamp.from(at))
                .param("note", note)
                .update();
    }

    private WorkOrderDto mapWorkOrder(ResultSet rs, int i) throws SQLException {
        String hold = rs.getString("hold_reason");
        Timestamp due = rs.getTimestamp("due_at");
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp completed = rs.getTimestamp("completed_at");
        Timestamp closed = rs.getTimestamp("closed_at");
        return new WorkOrderDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("number"),
                rs.getObject("asset_id", UUID.class),
                WorkOrderType.valueOf(rs.getString("type")),
                rs.getString("title"),
                rs.getString("description"),
                rs.getString("priority"),
                WorkOrderStatus.valueOf(rs.getString("status")),
                hold != null ? HoldReason.valueOf(hold) : null,
                rs.getString("requested_by"),
                rs.getString("assigned_to"),
                due != null ? due.toInstant() : null,
                started != null ? started.toInstant() : null,
                completed != null ? completed.toInstant() : null,
                closed != null ? closed.toInstant() : null,
                rs.getObject("failure_mode_id", UUID.class),
                rs.getObject("cause_id", UUID.class),
                rs.getObject("mechanism_id", UUID.class),
                rs.getObject("remedy_id", UUID.class),
                rs.getInt("downtime_min"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getLong("version"));
    }

    private TaxonomyItemDto mapTaxonomy(ResultSet rs, int i) throws SQLException {
        return new TaxonomyItemDto(
                rs.getObject("id", UUID.class),
                rs.getObject("tenant_id", UUID.class),
                rs.getString("category"),
                rs.getString("code"),
                rs.getString("name"));
    }
}
