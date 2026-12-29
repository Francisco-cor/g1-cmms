package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record WorkOrderCompletedEvent(
        UUID eventId,
        UUID tenantId,
        UUID workOrderId,
        String number,
        UUID assetId,
        @Nullable UUID failureModeId,
        int downtimeMin,
        Instant completedAt) {}
