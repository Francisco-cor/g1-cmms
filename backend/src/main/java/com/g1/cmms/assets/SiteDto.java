package com.g1.cmms.assets;

import java.time.Instant;
import java.util.UUID;

public record SiteDto(UUID id, UUID tenantId, String name, Instant createdAt) {}
