package com.g1.cmms.preventive.internal;

import com.g1.cmms.preventive.PmPlanDto;
import com.g1.cmms.preventive.PmPreviewItem;
import com.g1.cmms.preventive.TriggerType;
import com.g1.cmms.tenancy.TenantContext;
import com.g1.cmms.workorders.WorkOrderDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/pm-plans")
public class PreventiveController {

    private final PreventiveService preventiveService;

    public PreventiveController(PreventiveService preventiveService) {
        this.preventiveService = preventiveService;
    }

    public record CreatePmPlanRequest(
            @NotNull UUID assetId,
            @NotBlank String name,
            @NotNull TriggerType triggerType,
            @Nullable String rrule,
            @Nullable UUID meterId,
            @Nullable Double everyUnits,
            @Min(0) int leadDays,
            @Nullable List<String> taskTemplate,
            @Nullable Instant nextDueAt) {}

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public List<PmPlanDto> list() {
        return preventiveService.listPlans(TenantContext.currentTenantId());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public PmPlanDto create(@Valid @RequestBody CreatePmPlanRequest req) {
        return preventiveService.createPlan(
                TenantContext.currentTenantId(),
                new PreventiveService.CreatePmPlanCommand(
                        req.assetId(),
                        req.name(),
                        req.triggerType(),
                        req.rrule(),
                        req.meterId(),
                        req.everyUnits(),
                        req.leadDays(),
                        req.taskTemplate(),
                        req.nextDueAt()));
    }

    @GetMapping("/{id}/preview")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public List<PmPreviewItem> preview(@PathVariable UUID id, @RequestParam Instant from, @RequestParam Instant to) {
        return preventiveService.previewPlan(TenantContext.currentTenantId(), id, from, to);
    }

    public record PatchPmPlanRequest(
            @Nullable String name,
            @Nullable Boolean active,
            @Nullable Integer leadDays,
            @Nullable String rrule) {}

    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public PmPlanDto patch(@PathVariable UUID id, @Valid @RequestBody PatchPmPlanRequest req) {
        return preventiveService.patchPlan(
                TenantContext.currentTenantId(), id, req.name(), req.active(), req.leadDays(), req.rrule());
    }

    @PostMapping("/generate")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public List<WorkOrderDto> generateNow() {
        return preventiveService.generateDueCalendarWorkOrders(TenantContext.currentTenantId(), Instant.now());
    }
}
