package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.UUID;

public record WorkOrderCreatedEvent(
        UUID eventId,
        UUID tenantId,
        UUID workOrderId,
        String number,
        UUID assetId,
        WorkOrderType type,
        String priority,
        Instant occurredAt) {}
