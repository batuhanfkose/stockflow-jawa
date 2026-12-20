package com.stockflow.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Atomically updates stock for several products in the same process. */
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
            List<StockLedger.IssueLine> lines = parseLines(request, StockLedger.IssueLine::new);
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

    @PostMapping("/batch-receipts")
    public Map<String, Long> receive(@RequestBody BatchRequest request) {
        try {
            List<StockLedger.ReceiptLine> lines = parseLines(request, StockLedger.ReceiptLine::new);
            return ledger.receiveBatch(lines);
        } catch (StockLedger.UnknownProductException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found", e);
        } catch (ArithmeticException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Batch quantity exceeds supported range", e);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    private <T> List<T> parseLines(BatchRequest request, java.util.function.BiFunction<String, Long, T> factory) {
        if (request == null || request.lines() == null || request.lines().isEmpty() || request.lines().size() > 100) {
            throw new IllegalArgumentException("Batch must contain 1–100 lines");
        }
        List<T> lines = new ArrayList<>();
        for (Line line : request.lines()) {
            if (line == null) throw new IllegalArgumentException("Stock line is required");
            long quantity = new StockController.Adjustment(line.quantity()).exactQuantity();
            lines.add(factory.apply(line.sku(), quantity));
        }
        return lines;
    }

    public record BatchRequest(List<Line> lines) {}
    public record Line(String sku, BigDecimal quantity) {}
}