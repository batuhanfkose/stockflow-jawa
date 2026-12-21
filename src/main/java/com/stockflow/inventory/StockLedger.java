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

    public synchronized void validateIssueBatch(List<IssueLine> lines) {
        if (lines == null || lines.isEmpty() || lines.size() > 100) {
            throw new IllegalArgumentException("Batch must contain 1–100 lines");
        }
        Map<String, Long> totals = new java.util.LinkedHashMap<>();
        for (IssueLine line : lines) {
            if (line == null) throw new IllegalArgumentException("Issue line is required");
            requirePositive(line.quantity());
            String key = canonicalSku(line.sku());
            totals.merge(key, line.quantity(), Math::addExact);
        }
        for (var entry : totals.entrySet()) {
            long current = balances.getOrDefault(entry.getKey(), 0L);
            if (entry.getValue() > current) throw new InsufficientStockException();
        }
    }

    /** Applies all requested issues together, or leaves every balance unchanged. */
    public synchronized Map<String, Long> issueBatch(List<IssueLine> lines) {
        validateIssueBatch(lines);
        Map<String, Long> totals = new java.util.LinkedHashMap<>();
        for (IssueLine line : lines) {
            String key = canonicalSku(line.sku());
            totals.merge(key, line.quantity(), Math::addExact);
        }
        Map<String, Long> updated = new java.util.LinkedHashMap<>();
        for (var entry : totals.entrySet()) {
            long current = balances.getOrDefault(entry.getKey(), 0L);
            updated.put(entry.getKey(), current - entry.getValue());
        }
        for (var entry : totals.entrySet()) {
            record(entry.getKey(), StockMovement.Kind.ISSUE, entry.getValue(), updated.get(entry.getKey()));
        }
        return java.util.Collections.unmodifiableMap(updated);
    }

    /** Applies all requested receipts together, or leaves every balance unchanged. */
    public synchronized Map<String, Long> receiveBatch(List<ReceiptLine> lines) {
        if (lines == null || lines.isEmpty() || lines.size() > 100) {
            throw new IllegalArgumentException("Batch must contain 1–100 lines");
        }
        Map<String, Long> totals = new java.util.LinkedHashMap<>();
        for (ReceiptLine line : lines) {
            if (line == null) throw new IllegalArgumentException("Receipt line is required");
            requirePositive(line.quantity());
            String key = canonicalSku(line.sku());
            totals.merge(key, line.quantity(), Math::addExact);
        }
        Map<String, Long> updated = new java.util.LinkedHashMap<>();
        for (var entry : totals.entrySet()) {
            long current = balances.getOrDefault(entry.getKey(), 0L);
            long next = Math.addExact(current, entry.getValue());
            updated.put(entry.getKey(), next);
        }
        // No mutations until every line has passed validation.
        for (var entry : totals.entrySet()) {
            record(entry.getKey(), StockMovement.Kind.RECEIPT, entry.getValue(), updated.get(entry.getKey()));
        }
        return java.util.Collections.unmodifiableMap(updated);
    }

    public record IssueLine(String sku, long quantity) {}
    public record ReceiptLine(String sku, long quantity) {}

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
