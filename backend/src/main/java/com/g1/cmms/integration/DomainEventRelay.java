package com.g1.cmms.integration;

import com.g1.cmms.inventory.PartBelowReorderPointEvent;
import com.g1.cmms.workorders.WorkOrderCompletedEvent;
import com.g1.cmms.workorders.WorkOrderCreatedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Integration boundary listener for domain events destined for G2 (externalized via transactional outbox in F4).
 */
@Component
public class DomainEventRelay {

    private static final Logger log = LoggerFactory.getLogger(DomainEventRelay.class);

    @EventListener
    public void onWorkOrderCreated(WorkOrderCreatedEvent event) {
        log.debug(
                "DomainEvent[WorkOrderCreated] tenant={} wo={} number={}",
                event.tenantId(),
                event.workOrderId(),
                event.number());
    }

    @EventListener
    public void onWorkOrderCompleted(WorkOrderCompletedEvent event) {
        log.debug(
                "DomainEvent[WorkOrderCompleted] tenant={} wo={} downtimeMin={}",
                event.tenantId(),
                event.workOrderId(),
                event.downtimeMin());
    }

    @EventListener
    public void onPartBelowReorder(PartBelowReorderPointEvent event) {
        log.debug(
                "DomainEvent[PartBelowReorderPoint] tenant={} sku={} remaining={}",
                event.tenantId(),
                event.sku(),
                event.remainingQty());
    }
}
