package com.g1.cmms.assets;

import java.time.Instant;
import java.util.UUID;

public record MeterReadingDto(UUID id, UUID meterId, double value, Instant readAt) {}
