package com.stockflow.inventory;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/products/{sku}/stock")
public class StockController {
    private final StockLedger ledger;

    public StockController(StockLedger ledger) {
        this.ledger = ledger;
    }

    @GetMapping
    public Balance balance(@PathVariable("sku") String sku) {
        validateSku(sku);
        return execute(() -> new Balance(ledger.quantity(sku)));
    }

    @PostMapping("/receipts")
    public Balance receive(@PathVariable("sku") String sku, @RequestBody Adjustment request) {
        validateSku(sku);
        return execute(() -> new Balance(ledger.receive(sku, request.exactQuantity())));
    }

    @PostMapping("/issues")
    public Balance issue(@PathVariable("sku") String sku, @RequestBody Adjustment request) {
        validateSku(sku);
        return execute(() -> new Balance(ledger.issue(sku, request.exactQuantity())));
    }

    @GetMapping("/movements")
    public List<StockMovement> movements(@PathVariable("sku") String sku) {
        validateSku(sku);
        return execute(() -> ledger.history(sku));
    }

    private static void validateSku(String sku) {
        if (sku == null || sku.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "SKU is required");
        }
    }

    private static <T> T execute(Supplier<T> action) {
        try {
            return action.get();
        } catch (StockLedger.UnknownProductException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found", e);
        } catch (StockLedger.InsufficientStockException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock", e);
        } catch (ArithmeticException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Stock balance exceeds supported range", e);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    public record Adjustment(BigDecimal quantity) {
        long exactQuantity() {
            if (quantity == null) throw new IllegalArgumentException("Quantity is required");
            try {
                long val = quantity.longValueExact();
                if (val <= 0) throw new IllegalArgumentException("Quantity must be positive");
                return val;
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("Quantity must be a whole number within the supported range", e);
            }
        }
    }
    public record Balance(long quantity) {}
}