package com.g1.cmms.inventory;

import java.util.UUID;

public record StockLevelDto(UUID partId, UUID locationId, int qty, int reserved) {
    public int available() {
        return qty - reserved;
    }
}
