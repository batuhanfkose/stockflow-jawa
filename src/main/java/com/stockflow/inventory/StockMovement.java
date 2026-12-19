package com.stockflow.inventory;

import java.time.Instant;

/** Immutable record of a successful stock adjustment. */
public record StockMovement(String sku, Kind kind, long quantity, long balanceAfter, Instant occurredAt) {
    public enum Kind { RECEIPT, ISSUE }
}
