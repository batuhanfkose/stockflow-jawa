package com.stockflow.inventory;

import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/orders")
public class OrderValidationController {
    private final StockLedger ledger;

    public OrderValidationController(StockLedger ledger) {
        this.ledger = ledger;
    }

    @PostMapping("/validate")
    public ValidationResult validate(@RequestBody BatchStockController.BatchRequest request) {
        try {
            List<StockLedger.IssueLine> lines = new ArrayList<>();
            if (request == null || request.lines() == null || request.lines().isEmpty() || request.lines().size() > 100) {
                throw new IllegalArgumentException("Order must contain 1–100 lines");
            }
            for (BatchStockController.Line line : request.lines()) {
                if (line == null) throw new IllegalArgumentException("Order line is required");
                long quantity = new StockController.Adjustment(line.quantity()).exactQuantity();
                lines.add(new StockLedger.IssueLine(line.sku(), quantity));
            }
            ledger.validateIssueBatch(lines);
            return new ValidationResult(true, "Order can be fulfilled");
        } catch (StockLedger.UnknownProductException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found", e);
        } catch (StockLedger.InsufficientStockException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock for order fulfillment", e);
        } catch (ArithmeticException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Order quantity exceeds supported range", e);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    public record ValidationResult(boolean valid, String message) {}
}
