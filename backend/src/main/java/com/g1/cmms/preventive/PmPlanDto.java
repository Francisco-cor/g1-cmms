package com.g1.cmms.preventive;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record PmPlanDto(
        UUID id,
        UUID tenantId,
        UUID assetId,
        String name,
        TriggerType triggerType,
        @Nullable String rrule,
        @Nullable UUID meterId,
        @Nullable Double everyUnits,
        int leadDays,
        List<String> taskTemplate,
        @Nullable Instant nextDueAt,
        boolean active) {}
