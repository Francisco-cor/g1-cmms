package com.g1.cmms.assets.internal;

import com.g1.cmms.assets.AssetDto;
import com.g1.cmms.assets.AssetModelDto;
import com.g1.cmms.assets.AssetTreeNode;
import com.g1.cmms.assets.MeterDto;
import com.g1.cmms.assets.MeterReadingDto;
import com.g1.cmms.assets.SiteDto;
import com.g1.cmms.shared.CursorPage;
import com.g1.cmms.shared.DomainException;
import com.g1.cmms.tenancy.IdempotencyService;
import com.g1.cmms.tenancy.TenantContext;
import jakarta.validation.Valid;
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
public class AssetController {

    private final AssetService assetService;
    private final IdempotencyService idempotencyService;
    private final ObjectMapper objectMapper;

    public AssetController(
            AssetService assetService, IdempotencyService idempotencyService, ObjectMapper objectMapper) {
        this.assetService = assetService;
        this.idempotencyService = idempotencyService;
        this.objectMapper = objectMapper;
    }

    public record CreateAssetRequest(
            @Nullable UUID siteId,
            @Nullable UUID parentId,
            @Nullable UUID assetModelId,
            @NotBlank String code,
            @NotBlank String name,
            @Nullable String serial,
            @Nullable String criticality,
            @Nullable String status) {}

    public record PatchAssetRequest(
            @Nullable String name,
            @Nullable String serial,
            @Nullable String criticality,
            @Nullable String status,
            @Nullable UUID parentId) {}

    public record CreateMeterRequest(
            @NotNull UUID assetId,
            @NotBlank String name,
            @NotBlank String unit) {}

    public record RecordReadingRequest(
            double value, @Nullable Instant readAt) {}

    public record CreateSiteRequest(@NotBlank String name) {}

    public record CreateAssetModelRequest(
            @NotBlank String manufacturer, @NotBlank String model) {}

    @GetMapping("/assets")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public CursorPage<AssetDto> listAssets(
            @RequestParam(required = false) @Nullable String status,
            @RequestParam(required = false) @Nullable String criticality,
            @RequestParam(required = false) @Nullable String cursor,
            @RequestParam(defaultValue = "25") int limit) {
        return assetService.listAssets(TenantContext.currentTenantId(), status, criticality, cursor, limit);
    }

    @PostMapping("/assets")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public ResponseEntity<AssetDto> createAsset(@Valid @RequestBody CreateAssetRequest req) {
        AssetDto created = assetService.createAsset(
                TenantContext.currentTenantId(),
                new AssetService.CreateAssetCommand(
                        req.siteId(),
                        req.parentId(),
                        req.assetModelId(),
                        req.code(),
                        req.name(),
                        req.serial(),
                        req.criticality(),
                        req.status()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .eTag("\"" + created.version() + "\"")
                .body(created);
    }

    @GetMapping("/assets/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public ResponseEntity<AssetDto> getAsset(@PathVariable UUID id) {
        AssetDto asset = assetService
                .findById(TenantContext.currentTenantId(), id)
                .orElseThrow(() -> new DomainException.NotFoundException("Asset not found: " + id));
        return ResponseEntity.ok().eTag("\"" + asset.version() + "\"").body(asset);
    }

    @PatchMapping("/assets/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public ResponseEntity<AssetDto> patchAsset(
            @PathVariable UUID id,
            @RequestHeader(value = HttpHeaders.IF_MATCH, required = false) @Nullable String ifMatch,
            @Valid @RequestBody PatchAssetRequest req) {
        Long expectedVersion = parseEtag(ifMatch);
        AssetDto updated = assetService.patchAsset(
                TenantContext.currentTenantId(),
                id,
                new AssetService.PatchAssetCommand(
                        req.name(), req.serial(), req.criticality(), req.status(), req.parentId()),
                expectedVersion);
        return ResponseEntity.ok().eTag("\"" + updated.version() + "\"").body(updated);
    }

    @GetMapping("/assets/{id}/tree")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public AssetTreeNode getTree(@PathVariable UUID id) {
        return assetService.getAssetTree(TenantContext.currentTenantId(), id);
    }

    @PostMapping("/meters")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public MeterDto createMeter(@Valid @RequestBody CreateMeterRequest req) {
        return assetService.createMeter(
                TenantContext.currentTenantId(),
                new AssetService.CreateMeterCommand(req.assetId(), req.name(), req.unit()));
    }

    @PostMapping("/meters/{id}/readings")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN')")
    public MeterDto recordReading(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = false) @Nullable String idempotencyKey,
            @Valid @RequestBody RecordReadingRequest req) {
        UUID tenantId = TenantContext.currentTenantId();
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            String hash = IdempotencyService.sha256("METER_READING:" + id + ":" + objectMapper.writeValueAsString(req));
            return idempotencyService.executeIdempotent(
                    tenantId,
                    idempotencyKey,
                    hash,
                    201,
                    () -> assetService.recordReading(tenantId, id, req.value(), req.readAt()),
                    MeterDto.class);
        }
        return assetService.recordReading(tenantId, id, req.value(), req.readAt());
    }

    @GetMapping("/meters/{id}/readings")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','VIEWER')")
    public List<MeterReadingDto> listReadings(@PathVariable UUID id, @RequestParam(defaultValue = "50") int limit) {
        return assetService.listMeterReadings(TenantContext.currentTenantId(), id, limit);
    }

    @GetMapping("/sites")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<SiteDto> listSites() {
        return assetService.listSites(TenantContext.currentTenantId());
    }

    @PostMapping("/sites")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public SiteDto createSite(@Valid @RequestBody CreateSiteRequest req) {
        return assetService.createSite(TenantContext.currentTenantId(), req.name());
    }

    @GetMapping("/asset-models")
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER','TECHNICIAN','REQUESTER','VIEWER')")
    public List<AssetModelDto> listAssetModels() {
        return assetService.listAssetModels(TenantContext.currentTenantId());
    }

    @PostMapping("/asset-models")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','PLANNER')")
    public AssetModelDto createAssetModel(@Valid @RequestBody CreateAssetModelRequest req) {
        return assetService.createAssetModel(TenantContext.currentTenantId(), req.manufacturer(), req.model());
    }

    private @Nullable Long parseEtag(@Nullable String ifMatch) {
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
}
