package com.g1.cmms.integration;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** CloudEvents 1.0 envelope for G1 -> G2 domain event propagation (SNS -> SQS). */
public record CloudEventEnvelope(
        String specversion,
        String id,
        String source,
        String type,
        String tenantid,
        String dataschema,
        Instant time,
        Map<String, Object> data) {

    public static CloudEventEnvelope of(
            UUID eventId, UUID tenantid, String type, String schemaVersion, Instant time, Map<String, Object> data) {
        return new CloudEventEnvelope(
                "1.0",
                eventId.toString(),
                "/g1-cmms",
                type,
                tenantid.toString(),
                "https://g1-cmms.dev/schemas/" + type + "/v" + schemaVersion + ".json",
                time,
                data);
    }
}
