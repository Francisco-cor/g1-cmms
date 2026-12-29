package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record WorkOrderDto(
        UUID id,
        UUID tenantId,
        String number,
        UUID assetId,
        WorkOrderType type,
        String title,
        @Nullable String description,
        String priority,
        WorkOrderStatus status,
        @Nullable HoldReason holdReason,
        @Nullable String requestedBy,
        @Nullable String assignedTo,
        @Nullable Instant dueAt,
        @Nullable Instant startedAt,
        @Nullable Instant completedAt,
        @Nullable Instant closedAt,
        @Nullable UUID failureModeId,
        @Nullable UUID causeId,
        @Nullable UUID mechanismId,
        @Nullable UUID remedyId,
        int downtimeMin,
        Instant createdAt,
        long version) {}
