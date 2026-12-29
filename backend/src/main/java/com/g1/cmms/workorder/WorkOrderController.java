package com.g1.cmms.workorder;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/work-orders")
@CrossOrigin(origins = "*")
public class WorkOrderController {

    private final WorkOrderRepository repository;

    public WorkOrderController(WorkOrderRepository repository) {
        this.repository = repository;
    }

    public record CreateWorkOrderRequest(
            @NotNull UUID assetId,
            @NotBlank String title,
            String description,
            String status,
            String priority) {}

    @GetMapping
    public List<WorkOrder> list() {
        return repository.findAll();
    }

    @GetMapping("/{id}")
    public WorkOrder get(@PathVariable UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Work order not found"));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WorkOrder create(@Valid @RequestBody CreateWorkOrderRequest req) {
        WorkOrder wo = new WorkOrder(
                UUID.randomUUID(),
                req.assetId(),
                req.title(),
                req.description(),
                req.status() != null && !req.status().isBlank() ? req.status() : "OPEN",
                req.priority() != null && !req.priority().isBlank() ? req.priority() : "MEDIUM",
                Instant.now());
        return repository.save(wo);
    }

    @PutMapping("/{id}")
    public WorkOrder update(@PathVariable UUID id, @Valid @RequestBody CreateWorkOrderRequest req) {
        WorkOrder wo = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Work order not found"));
        wo.setAssetId(req.assetId());
        wo.setTitle(req.title());
        wo.setDescription(req.description());
        if (req.status() != null && !req.status().isBlank()) {
            wo.setStatus(req.status());
        }
        if (req.priority() != null && !req.priority().isBlank()) {
            wo.setPriority(req.priority());
        }
        return repository.save(wo);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        if (!repository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Work order not found");
        }
        repository.deleteById(id);
    }
}
