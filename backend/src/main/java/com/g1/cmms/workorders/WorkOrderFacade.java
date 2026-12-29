package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public interface WorkOrderFacade {
    WorkOrderDto createPreventiveWorkOrder(
            UUID tenantId,
            UUID assetId,
            String title,
            @Nullable String description,
            Instant dueAt,
            List<String> taskDescriptions,
            String actor);
}
