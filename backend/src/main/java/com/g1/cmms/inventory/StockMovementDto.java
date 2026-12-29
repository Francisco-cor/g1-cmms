package com.g1.cmms.inventory;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record StockMovementDto(
        UUID id,
        UUID tenantId,
        UUID partId,
        UUID locationId,
        int qty,
        String reason,
        @Nullable UUID workOrderId,
        String actor,
        Instant at) {}
