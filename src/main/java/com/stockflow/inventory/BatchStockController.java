package com.stockflow.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Atomically issues stock for several products in the same process. */
@RestController
@RequestMapping("/api/stock")
public class BatchStockController {
    private final StockLedger ledger;

    public BatchStockController(StockLedger ledger) {
        this.ledger = ledger;
    }

    @PostMapping("/batch-issues")
    public Map<String, Long> issue(@RequestBody BatchRequest request) {
        try {
            if (request.lines() == null || request.lines().isEmpty() || request.lines().size() > 100) {
                throw new IllegalArgumentException("Batch must contain 1–100 lines");
            }
            List<StockLedger.IssueLine> lines = new ArrayList<>();
            for (Line line : request.lines()) {
                if (line == null) throw new IllegalArgumentException("Issue line is required");
                long quantity = new StockController.Adjustment(line.quantity()).exactQuantity();
                lines.add(new StockLedger.IssueLine(line.sku(), quantity));
            }
            return ledger.issueBatch(lines);
        } catch (StockLedger.UnknownProductException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found", e);
        } catch (StockLedger.InsufficientStockException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Insufficient stock", e);
        } catch (ArithmeticException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Batch quantity exceeds supported range", e);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    public record BatchRequest(List<Line> lines) {}
    public record Line(String sku, BigDecimal quantity) {}
}
