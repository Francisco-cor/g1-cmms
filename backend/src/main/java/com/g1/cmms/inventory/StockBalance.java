package com.g1.cmms.inventory;

import com.g1.cmms.shared.DomainException;

/** Pure domain model of a spare-part balance enforcing non-negative stock and reservation invariants. */
public record StockBalance(int qty, int reserved) {

    public StockBalance {
        if (qty < 0 || reserved < 0 || reserved > qty) {
            throw new IllegalArgumentException("Invalid stock invariant: qty=" + qty + ", reserved=" + reserved);
        }
    }

    public int available() {
        return qty - reserved;
    }

    public StockBalance receive(int amount) {
        requirePositive(amount);
        return new StockBalance(qty + amount, reserved);
    }

    public StockBalance reserve(int amount) {
        requirePositive(amount);
        if (available() < amount) {
            throw new DomainException.ConflictException("Insufficient available stock to reserve " + amount);
        }
        return new StockBalance(qty, reserved + amount);
    }

    public StockBalance release(int amount) {
        requirePositive(amount);
        if (reserved < amount) {
            throw new DomainException.ConflictException("Insufficient reserved stock to release " + amount);
        }
        return new StockBalance(qty, reserved - amount);
    }

    public StockBalance issue(int amount) {
        requirePositive(amount);
        if (qty < amount) {
            throw new DomainException.ConflictException("Insufficient stock to issue " + amount);
        }
        int newReserved = Math.max(0, reserved - amount);
        if (newReserved > qty - amount) {
            throw new DomainException.ConflictException("Cannot issue stock locked by other reservations");
        }
        return new StockBalance(qty - amount, newReserved);
    }

    private static void requirePositive(int amount) {
        if (amount <= 0) {
            throw new DomainException.BadRequestException("Quantity must be positive");
        }
    }
}
