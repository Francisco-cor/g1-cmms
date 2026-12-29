package com.g1.cmms.assets;

import java.time.Instant;
import java.util.UUID;

public record MeterDto(
        UUID id, UUID tenantId, UUID assetId, String name, String unit, double lastValue, Instant createdAt) {}
