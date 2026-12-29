package com.g1.cmms.integration;

public interface OutboxPublisher {
    void publish(CloudEventEnvelope envelope);
}
