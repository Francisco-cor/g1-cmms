package com.g1.cmms.inventory;

import java.time.Instant;
import java.util.UUID;

public record PartBelowReorderPointEvent(
        UUID eventId, UUID tenantId, UUID partId, String sku, int remainingQty, int reorderPoint, Instant occurredAt) {}
