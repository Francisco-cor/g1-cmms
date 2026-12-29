package com.g1.cmms.inventory;

import java.util.UUID;

public interface InventoryFacade {
    StockLevelDto applyWorkOrderPartAction(
            UUID tenantId, UUID workOrderId, UUID partId, UUID locationId, int qty, PartAction action, String actor);
}
