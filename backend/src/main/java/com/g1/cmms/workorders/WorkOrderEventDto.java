package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record WorkOrderEventDto(
        UUID id,
        UUID tenantId,
        UUID workOrderId,
        @Nullable WorkOrderStatus fromStatus,
        WorkOrderStatus toStatus,
        String actor,
        Instant at,
        @Nullable String note) {}
