package com.g1.cmms.assets;

import java.time.Instant;
import java.util.UUID;

public record AssetModelDto(UUID id, UUID tenantId, String manufacturer, String model, Instant createdAt) {}
