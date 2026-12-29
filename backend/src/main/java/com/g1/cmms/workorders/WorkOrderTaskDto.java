package com.g1.cmms.workorders;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record WorkOrderTaskDto(
        UUID id,
        UUID workOrderId,
        int seq,
        String description,
        boolean done,
        @Nullable String doneBy,
        @Nullable Instant doneAt) {}
