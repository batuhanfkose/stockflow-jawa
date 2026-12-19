package com.stockflow.product;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** In-memory catalog for the initial REST API; not persistent across restarts. */
public final class ProductCatalog {
    private final ConcurrentMap<String, Product> products = new ConcurrentHashMap<>();

    public Product create(String sku, String name) {
        String key = normalizeSku(sku);
        Product product = new Product(key, normalizeName(name));
        if (products.putIfAbsent(key, product) != null) {
            throw new DuplicateSkuException(key);
        }
        return product;
    }

    public Optional<Product> rename(String sku, String name) {
        String key = normalizeSku(sku);
        String normalized = normalizeName(name);
        return Optional.ofNullable(products.computeIfPresent(key, (k, old) -> new Product(k, normalized)));
    }

    private static String normalizeName(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 120) {
            throw new IllegalArgumentException("Product name must contain 1–120 characters");
        }
        return name.strip();
    }

    public Optional<Product> find(String sku) {
        return Optional.ofNullable(products.get(normalizeSku(sku)));
    }

    public List<Product> list() {
        return products.values().stream()
                .sorted(Comparator.comparing(Product::sku))
                .toList();
    }

    public List<Product> search(String query) {
        if (query == null || query.isBlank()) return list();
        String term = query.strip().toLowerCase(Locale.ROOT);
        return list().stream()
                .filter(p -> p.sku().toLowerCase(Locale.ROOT).contains(term)
                        || p.name().toLowerCase(Locale.ROOT).contains(term))
                .toList();
    }

    private static String normalizeSku(String sku) {
        if (sku == null || !sku.strip().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,31}")) {
            throw new IllegalArgumentException("SKU must contain 1–32 ASCII letters, digits, hyphens or underscores");
        }
        return sku.strip().toUpperCase(Locale.ROOT);
    }

    public static final class DuplicateSkuException extends RuntimeException {
        public DuplicateSkuException(String sku) {
            super("Product SKU already exists: " + sku);
        }
    }
}
