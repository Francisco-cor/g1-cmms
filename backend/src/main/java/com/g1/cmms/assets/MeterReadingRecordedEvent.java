package com.g1.cmms.assets;

import java.time.Instant;
import java.util.UUID;

public record MeterReadingRecordedEvent(UUID tenantId, UUID meterId, UUID assetId, double value, Instant readAt) {}
