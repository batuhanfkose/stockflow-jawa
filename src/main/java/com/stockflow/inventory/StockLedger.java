package com.stockflow.inventory;

import com.stockflow.product.ProductCatalog;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/** Process-local stock ledger; synchronized operations prevent overselling. */
public final class StockLedger {
    private static final int HISTORY_LIMIT = 100;
    private final ProductCatalog catalog;
    private final Clock clock;
    private final Map<String, Deque<StockMovement>> movements = new HashMap<>();
    private final Map<String, Long> balances = new HashMap<>();

    public StockLedger(ProductCatalog catalog) {
        this(catalog, Clock.systemUTC());
    }

    StockLedger(ProductCatalog catalog, Clock clock) {
        this.catalog = Objects.requireNonNull(catalog);
        this.clock = Objects.requireNonNull(clock);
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
        record(key, StockMovement.Kind.RECEIPT, quantity, updated);
        return updated;
    }

    public synchronized long issue(String sku, long quantity) {
        requirePositive(quantity);
        String key = canonicalSku(sku);
        long current = balances.getOrDefault(key, 0L);
        if (quantity > current) throw new InsufficientStockException();
        long updated = current - quantity;
        record(key, StockMovement.Kind.ISSUE, quantity, updated);
        return updated;
    }

    public synchronized List<StockMovement> history(String sku) {
        var history = movements.get(canonicalSku(sku));
        return history == null ? List.of() : List.copyOf(history);
    }

    private void record(String key, StockMovement.Kind kind, long quantity, long updated) {
        var movement = new StockMovement(key, kind, quantity, updated, clock.instant());
        var history = movements.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        history.addFirst(movement);
        if (history.size() > HISTORY_LIMIT) history.removeLast();
        balances.put(key, updated);
    }

    private static void requirePositive(long quantity) {
        if (quantity <= 0) throw new IllegalArgumentException("Quantity must be positive");
    }

    public static final class UnknownProductException extends RuntimeException {}
    public static final class InsufficientStockException extends RuntimeException {}
}
