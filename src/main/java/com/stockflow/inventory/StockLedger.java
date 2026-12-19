package com.stockflow.inventory;

import com.stockflow.product.ProductCatalog;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Process-local stock ledger; synchronized operations prevent overselling. */
public final class StockLedger {
    private final ProductCatalog catalog;
    private final Map<String, Long> balances = new HashMap<>();

    public StockLedger(ProductCatalog catalog) {
        this.catalog = Objects.requireNonNull(catalog);
    }

    private String canonicalSku(String sku) {
        return catalog.find(sku).orElseThrow(UnknownProductException::new).sku();
    }

    public synchronized long quantity(String sku) {
        return balances.getOrDefault(canonicalSku(sku), 0L);
    }

    public synchronized long receive(String sku, long quantity) {
        requirePositive(quantity);
        String key = canonicalSku(sku);
        long updated = Math.addExact(balances.getOrDefault(key, 0L), quantity);
        balances.put(key, updated);
        return updated;
    }

    public synchronized long issue(String sku, long quantity) {
        requirePositive(quantity);
        String key = canonicalSku(sku);
        long current = balances.getOrDefault(key, 0L);
        if (quantity > current) throw new InsufficientStockException();
        long updated = current - quantity;
        balances.put(key, updated);
        return updated;
    }

    private static void requirePositive(long quantity) {
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be positive");
    }

    public static final class UnknownProductException extends RuntimeException {}
    public static final class InsufficientStockException extends RuntimeException {}
}
