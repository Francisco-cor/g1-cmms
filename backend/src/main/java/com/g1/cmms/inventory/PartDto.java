package com.g1.cmms.inventory;

import java.time.Instant;
import java.util.UUID;

public record PartDto(
        UUID id, UUID tenantId, String sku, String name, String unit, int reorderPoint, Instant createdAt) {}
