package com.g1.cmms.assets;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record AssetDto(
        UUID id,
        UUID tenantId,
        @Nullable UUID siteId,
        @Nullable UUID parentId,
        @Nullable UUID assetModelId,
        String code,
        String name,
        @Nullable String serial,
        String criticality,
        String status,
        Instant createdAt,
        long version) {}
