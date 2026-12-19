package com.stockflow.inventory;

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
        return execute(() -> new Balance(ledger.quantity(sku)));
    }

    @PostMapping("/receipts")
    public Balance receive(@PathVariable("sku") String sku, @RequestBody Adjustment request) {
        return execute(() -> new Balance(ledger.receive(sku, request.quantity())));
    }

    @PostMapping("/issues")
    public Balance issue(@PathVariable("sku") String sku, @RequestBody Adjustment request) {
        return execute(() -> new Balance(ledger.issue(sku, request.quantity())));
    }

    @GetMapping("/movements")
    public List<StockMovement> movements(@PathVariable("sku") String sku) {
        return execute(() -> ledger.history(sku));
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

    public record Adjustment(long quantity) {}
    public record Balance(long quantity) {}
}
