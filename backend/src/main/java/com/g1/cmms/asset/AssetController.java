package com.g1.cmms.asset;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/assets")
@CrossOrigin(origins = "*")
public class AssetController {

    private final AssetRepository repository;

    public AssetController(AssetRepository repository) {
        this.repository = repository;
    }

    public record CreateAssetRequest(@NotBlank String code, @NotBlank String name, String status) {}

    @GetMapping
    public List<Asset> list() {
        return repository.findAll();
    }

    @GetMapping("/{id}")
    public Asset get(@PathVariable UUID id) {
        return repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found"));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Asset create(@Valid @RequestBody CreateAssetRequest req) {
        Asset asset = new Asset(
                UUID.randomUUID(),
                req.code(),
                req.name(),
                req.status() != null && !req.status().isBlank() ? req.status() : "OPERATIONAL",
                Instant.now());
        return repository.save(asset);
    }

    @PutMapping("/{id}")
    public Asset update(@PathVariable UUID id, @Valid @RequestBody CreateAssetRequest req) {
        Asset asset = repository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found"));
        asset.setCode(req.code());
        asset.setName(req.name());
        if (req.status() != null && !req.status().isBlank()) {
            asset.setStatus(req.status());
        }
        return repository.save(asset);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        if (!repository.existsById(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Asset not found");
        }
        repository.deleteById(id);
    }
}
