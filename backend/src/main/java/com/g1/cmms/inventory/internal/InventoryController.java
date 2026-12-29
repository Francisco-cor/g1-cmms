package com.g1.cmms.inventory.internal;

import com.g1.cmms.inventory.PartDto;
import com.g1.cmms.inventory.StockLevelDto;
import com.g1.cmms.inventory.StockMovementDto;
import com.g1.cmms.tenancy.TenantContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    public record CreatePartRequest(
            @NotBlank String sku,
            @NotBlank String name,
            @NotBlank String unit,
            @Min(0) int reorderPoint) {}

    public record CreateLocationRequest(@NotBlank String name) {}

    public record ReceiveStockRequest(
            @NotNull UUID locationId, @Min(1) int qty) {}

    @GetMapping("/parts")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public List<PartDto> listParts() {
        return inventoryService.listParts(TenantContext.currentTenantId());
    }

    @PostMapping("/parts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public PartDto createPart(@Valid @RequestBody CreatePartRequest req) {
        return inventoryService.createPart(
                TenantContext.currentTenantId(), req.sku(), req.name(), req.unit(), req.reorderPoint());
    }

    @GetMapping("/parts/{id}/movements")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public List<StockMovementDto> listMovements(@PathVariable UUID id) {
        return inventoryService.listMovements(TenantContext.currentTenantId(), id);
    }

    @PostMapping("/parts/{id}/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public StockLevelDto receiveStock(@PathVariable UUID id, @Valid @RequestBody ReceiveStockRequest req) {
        return inventoryService.receiveStock(
                TenantContext.currentTenantId(), id, req.locationId(), req.qty(), TenantContext.currentActor());
    }

    @GetMapping("/stock-locations")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public List<InventoryService.StockLocationDto> listLocations() {
        return inventoryService.listLocations(TenantContext.currentTenantId());
    }

    @PostMapping("/stock-locations")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public InventoryService.StockLocationDto createLocation(@Valid @RequestBody CreateLocationRequest req) {
        return inventoryService.createLocation(TenantContext.currentTenantId(), req.name());
    }
}
