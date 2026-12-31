package com.g1.cmms.workorders.internal;

import com.g1.cmms.inventory.PartAction;
import com.g1.cmms.inventory.StockLevelDto;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.IdempotencyService;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.HoldReason;
import com.g1.cmms.workorders.WorkOrderAttachmentDto;
import com.g1.cmms.workorders.WorkOrderDto;
import com.g1.cmms.workorders.WorkOrderEventDto;
import com.g1.cmms.workorders.WorkOrderStatus;
import com.g1.cmms.workorders.WorkOrderTaskDto;
import com.g1.cmms.workorders.WorkOrderType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1")
public class WorkOrderController {

    private final WorkOrderService workOrderService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;

    public WorkOrderController(
            WorkOrderService workOrderService, IdempotencyService idempotencyService, ObjectMapper objectMapper) {
        this.workOrderService = workOrderService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
    }

    public record CreateWorkOrderRequest(
            @NotNull UUID assetId,
            @Nullable WorkOrderType type,
            @NotBlank String title,
            @Nullable String description,
            @Nullable String priority,
            @Nullable String assignedTo,
            @Nullable Instant dueAt,
            @Nullable List<String> taskDescriptions) {}

    public record TransitionRequest(
            @NotNull WorkOrderStatus to,
            @Nullable HoldReason holdReason,
            @Nullable String note,
            @Nullable String assignedTo,
            @Nullable UUID failureModeId,
            @Nullable UUID causeId,
            @Nullable UUID mechanismId,
            @Nullable UUID remedyId,
            @Nullable Integer downtimeMin) {}

    public record WorkOrderPartRequest(
            @NotNull UUID partId,
            @NotNull UUID locationId,
            @Min(1) int qty,
            @NotNull PartAction action) {}

    public record CreateTaxonomyRequest(
            @NotBlank String category,
            @NotBlank String code,
            @NotBlank String name) {}

    @GetMapping("/work-orders")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<WorkOrderDto> list(
            @RequestParam(required = false) @Nullable WorkOrderStatus status,
            @RequestParam(required = false) @Nullable UUID assetId) {
        return workOrderService.listWorkOrders(TenantContext.currentTenantId(), status, assetId);
    }

    @GetMapping("/work-orders/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public WorkOrderDto get(@PathVariable UUID id) {
        return workOrderService
                .findById(TenantContext.currentTenantId(), id)
                .orElseThrow(() -> new DomainException.NotFoundException("Work order not found: " + id));
    }

    @PostMapping("/work-orders")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','REQUESTER')")
    public WorkOrderDto create(
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody CreateWorkOrderRequest req) {
        UUID tenantId = TenantContext.currentTenantId();
        WorkOrderType type = req.type() != null ? req.type() : WorkOrderType.CORRECTIVE;
        String actor = TenantContext.currentActor();
        WorkOrderService.CreateWorkOrderCommand cmd = new WorkOrderService.CreateWorkOrderCommand(
                req.assetId(),
                type,
                req.title(),
                req.description(),
                req.priority(),
                req.assignedTo(),
                req.dueAt(),
                req.taskDescriptions());
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            String hash = IdempotencyService.sha256("CREATE:" + objectMapper.writeValueAsString(req));
            return idempotencyService.executeIdempotent(
                    tenantId,
                    idempotencyKey,
                    hash,
                    201,
                    () -> workOrderService.createWorkOrder(tenantId, cmd, actor),
                    WorkOrderDto.class);
        }
        return workOrderService.createWorkOrder(tenantId, cmd, actor);
    }

    @PostMapping("/work-orders/{id}/transitions")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN')")
    public WorkOrderDto transition(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody TransitionRequest req) {
        UUID tenantId = TenantContext.currentTenantId();
        String actor = TenantContext.currentActor();
        WorkOrderService.TransitionCommand cmd = new WorkOrderService.TransitionCommand(
                req.to(),
                req.holdReason(),
                req.note(),
                req.assignedTo(),
                req.failureModeId(),
                req.causeId(),
                req.mechanismId(),
                req.remedyId(),
                req.downtimeMin());
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            String hash = IdempotencyService.sha256("TRANSITION:" + id + ":" + objectMapper.writeValueAsString(req));
            return idempotencyService.executeIdempotent(
                    tenantId,
                    idempotencyKey,
                    hash,
                    200,
                    () -> workOrderService.transition(tenantId, id, cmd, actor),
                    WorkOrderDto.class);
        }
        return workOrderService.transition(tenantId, id, cmd, actor);
    }

    @GetMapping("/work-orders/{id}/events")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<WorkOrderEventDto> events(@PathVariable UUID id) {
        return workOrderService.listEvents(TenantContext.currentTenantId(), id);
    }

    @PostMapping("/work-orders/{id}/parts")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN')")
    public StockLevelDto applyPart(@PathVariable UUID id, @Valid @RequestBody WorkOrderPartRequest req) {
        return workOrderService.applyPart(
                TenantContext.currentTenantId(),
                id,
                req.partId(),
                req.locationId(),
                req.qty(),
                req.action(),
                TenantContext.currentActor());
    }

    public record PatchWorkOrderRequest(
            @Nullable String priority,
            @Nullable String assignedTo,
            @Nullable Instant dueAt) {}

    public record CreateTaskRequest(@NotBlank String description) {}

    public record ToggleTaskRequest(boolean done) {}

    public record PresignAttachmentRequest(
            @NotBlank String fileName,
            @NotBlank String contentType,
            @Min(1) long sizeBytes) {}

    @PatchMapping("/work-orders/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public ResponseEntity<WorkOrderDto> patch(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PatchWorkOrderRequest req) {
        Long expectedVersion = parseEtag(ifMatch);
        WorkOrderDto updated = workOrderService.patchWorkOrder(
                TenantContext.currentTenantId(),
                id,
                req.priority(),
                req.assignedTo(),
                req.dueAt(),
                expectedVersion,
                TenantContext.currentActor());
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").body(updated);
    }

    private static @Nullable Long parseEtag(@Nullable String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return null;
        }
        String cleaned = ifMatch.trim().replace("W/", "").replace("\"", "");
        try {
            return Long.parseLong(cleaned);
        } catch (NumberFormatException ex) {
            throw new DomainException.PreconditionFailedException("Malformed If-Match ETag: " + ifMatch);
        }
    }

    @GetMapping("/work-orders/{id}/tasks")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<WorkOrderTaskDto> listTasks(@PathVariable UUID id) {
        return workOrderService.listTasks(TenantContext.currentTenantId(), id);
    }

    @PostMapping("/work-orders/{id}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public WorkOrderTaskDto addTask(@PathVariable UUID id, @Valid @RequestBody CreateTaskRequest req) {
        return workOrderService.addTask(TenantContext.currentTenantId(), id, req.description());
    }

    @PatchMapping("/work-orders/{id}/tasks/{taskId}")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN')")
    public WorkOrderTaskDto toggleTask(
            @PathVariable UUID id, @PathVariable UUID taskId, @Valid @RequestBody ToggleTaskRequest req) {
        return workOrderService.toggleTask(
                TenantContext.currentTenantId(), id, taskId, req.done(), TenantContext.currentActor());
    }

    @PostMapping("/work-orders/{id}/attachments/presign")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN')")
    public WorkOrderAttachmentDto presignAttachment(
            @PathVariable UUID id, @Valid @RequestBody PresignAttachmentRequest req) {
        return workOrderService.presignAttachment(
                TenantContext.currentTenantId(),
                id,
                req.fileName(),
                req.contentType(),
                req.sizeBytes(),
                TenantContext.currentActor());
    }

    @GetMapping("/work-orders/{id}/attachments")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<WorkOrderAttachmentDto> listAttachments(@PathVariable UUID id) {
        return workOrderService.listAttachments(TenantContext.currentTenantId(), id);
    }

    @GetMapping("/failure-taxonomy")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<WorkOrderService.TaxonomyItemDto> listTaxonomy(
            @RequestParam(required = false) @Nullable String category) {
        return workOrderService.listTaxonomy(TenantContext.currentTenantId(), category);
    }

    @PostMapping("/failure-taxonomy")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public WorkOrderService.TaxonomyItemDto createTaxonomy(@Valid @RequestBody CreateTaxonomyRequest req) {
        return workOrderService.createTaxonomyItem(
                TenantContext.currentTenantId(), req.category(), req.code(), req.name());
    }
}
