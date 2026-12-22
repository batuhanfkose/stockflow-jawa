package com.stockflow.inventory;

import com.stockflow.product.ProductCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StockLedgerTest {
    private StockLedger ledger;

    @BeforeEach void setup() {
        var catalog = new ProductCatalog();
        catalog.create("A-1", "Watch");
        catalog.create("B-2", "Strap");
        ledger = new StockLedger(catalog);
    }

    @Test void tracksIndependentBalancesWithNormalizedSku() {
        assertEquals(0, ledger.quantity("a-1"));
        assertEquals(10, ledger.receive("a-1", 10));
        assertEquals(7, ledger.issue("A-1", 3));
        assertEquals(0, ledger.quantity("B-2"));
    }

    @Test void rejectsInvalidOperationsWithoutChangingBalance() {
        ledger.receive("A-1", 5);
        assertThrows(StockLedger.InsufficientStockException.class, () -> ledger.issue("A-1", 6));
        assertThrows(IllegalArgumentException.class, () -> ledger.receive("A-1", 0));
        assertThrows(IllegalArgumentException.class, () -> ledger.issue("A-1", -1));
        assertThrows(StockLedger.UnknownProductException.class, () -> ledger.quantity("MISSING"));
        assertEquals(5, ledger.quantity("A-1"));
    }

    @Test void overflowDoesNotCorruptStock() {
        ledger.receive("A-1", Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> ledger.receive("A-1", 1));
        assertEquals(Long.MAX_VALUE, ledger.quantity("A-1"));
    }
    @Test void historyRecordsOnlySuccessfulOperationsNewestFirst() {
        ledger.receive("A-1", 10);
        ledger.issue("a-1", 3);
        assertThrows(StockLedger.InsufficientStockException.class, () -> ledger.issue("A-1", 8));
        var history = ledger.history("a-1");
        assertEquals(2, history.size());
        assertEquals(StockMovement.Kind.ISSUE, history.getFirst().kind());
        assertEquals(7, history.getFirst().balanceAfter());
        assertEquals(StockMovement.Kind.RECEIPT, history.getLast().kind());
        assertThrows(UnsupportedOperationException.class, history::clear);
        assertTrue(ledger.history("B-2").isEmpty());
    }

    @Test void historyIsBoundedWithoutLosingBalance() {
        for (int i = 0; i < 105; i++) ledger.receive("A-1", 1);
        assertEquals(105, ledger.quantity("A-1"));
        assertEquals(100, ledger.history("A-1").size());
        assertEquals(6, ledger.history("A-1").getLast().balanceAfter());
    }
    @Test void concurrentIssuesCannotOversell() throws Exception {
        ledger.receive("A-1", 10);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(16)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var futures = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 40; i++) {
                futures.add(executor.submit(() -> {
                    gate.await();
                    try {
                        ledger.issue("A-1", 1);
                        return true;
                    } catch (StockLedger.InsufficientStockException expected) {
                        return false;
                    }
                }));
            }
            gate.countDown();
            int successes = 0;
            for (var future : futures) if (future.get(5, java.util.concurrent.TimeUnit.SECONDS)) successes++;
            assertEquals(10, successes);
            assertEquals(0, ledger.quantity("A-1"));
            assertEquals(11, ledger.history("A-1").size());
        }
    }

    @Test void concurrentReceiptsDoNotLoseUpdates() throws Exception {
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<Long>>();
            for (int i = 0; i < 80; i++) futures.add(executor.submit(() -> ledger.receive("A-1", 1)));
            for (var future : futures) future.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        assertEquals(80, ledger.quantity("A-1"));
        assertEquals(80, ledger.history("A-1").size());
    }
    @Test void batchAggregatesRepeatedSkusAndUpdatesAllBalances() {
        ledger.receive("A-1", 10);
        ledger.receive("B-2", 8);
        var result = ledger.issueBatch(java.util.List.of(
                new StockLedger.IssueLine("a-1", 2),
                new StockLedger.IssueLine("A-1", 3),
                new StockLedger.IssueLine("B-2", 4)));
        assertEquals(java.util.Map.of("A-1", 5L, "B-2", 4L), result);
        assertEquals(5, ledger.quantity("A-1"));
        assertEquals(4, ledger.quantity("B-2"));
        assertEquals(5, ledger.history("A-1").getFirst().quantity());
        assertEquals(2, ledger.history("A-1").size());
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
    }

    @Test void batchReceiptsAggregatesRepeatedSkusAndUpdatesAllBalances() {
        var result = ledger.receiveBatch(java.util.List.of(
                new StockLedger.ReceiptLine("a-1", 2),
                new StockLedger.ReceiptLine("A-1", 3),
                new StockLedger.ReceiptLine("B-2", 4)));
        assertEquals(java.util.Map.of("A-1", 5L, "B-2", 4L), result);
        assertEquals(5, ledger.quantity("A-1"));
        assertEquals(4, ledger.quantity("B-2"));
        assertThrows(UnsupportedOperationException.class, () -> result.clear());
    }

    @Test void batchFailureDoesNotChangeAnyBalanceOrHistory() {
        ledger.receive("A-1", 10);
        ledger.receive("B-2", 1);
        assertThrows(StockLedger.InsufficientStockException.class, () -> ledger.issueBatch(java.util.List.of(
                new StockLedger.IssueLine("A-1", 5), new StockLedger.IssueLine("B-2", 2))));
        assertThrows(StockLedger.UnknownProductException.class, () -> ledger.issueBatch(java.util.List.of(
                new StockLedger.IssueLine("A-1", 5), new StockLedger.IssueLine("UNKNOWN", 1))));
        assertThrows(ArithmeticException.class, () -> ledger.issueBatch(java.util.List.of(
                new StockLedger.IssueLine("A-1", Long.MAX_VALUE), new StockLedger.IssueLine("a-1", 1))));
        assertEquals(10, ledger.quantity("A-1"));
        assertEquals(1, ledger.quantity("B-2"));
        assertEquals(1, ledger.history("A-1").size());
        assertEquals(1, ledger.history("B-2").size());
    }

    @Test void batchReceiptsFailureDoesNotChangeAnyBalanceOrHistory() {
        ledger.receive("A-1", 10);
        assertThrows(StockLedger.UnknownProductException.class, () -> ledger.receiveBatch(java.util.List.of(
                new StockLedger.ReceiptLine("A-1", 5), new StockLedger.ReceiptLine("UNKNOWN", 1))));
        assertThrows(ArithmeticException.class, () -> ledger.receiveBatch(java.util.List.of(
                new StockLedger.ReceiptLine("A-1", Long.MAX_VALUE), new StockLedger.ReceiptLine("a-1", 1))));
        assertEquals(10, ledger.quantity("A-1"));
        assertEquals(1, ledger.history("A-1").size());
    }

    @Test void batchRejectsInvalidLinesAndSize() {
        assertThrows(IllegalArgumentException.class, () -> ledger.issueBatch(java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> ledger.issueBatch(java.util.List.of(
                new StockLedger.IssueLine("A-1", 0))));
        assertThrows(IllegalArgumentException.class, () -> ledger.issueBatch(java.util.Collections.nCopies(
                101, new StockLedger.IssueLine("A-1", 1))));

        assertThrows(IllegalArgumentException.class, () -> ledger.receiveBatch(java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> ledger.receiveBatch(java.util.List.of(
                new StockLedger.ReceiptLine("A-1", 0))));
        assertThrows(IllegalArgumentException.class, () -> ledger.receiveBatch(java.util.Collections.nCopies(
                101, new StockLedger.ReceiptLine("A-1", 1))));
    }

    @Test void batchIssueReadsEachInputLineOnlyOnce() {
        ledger.receive("A-1", 10);
        var reads = new java.util.concurrent.atomic.AtomicInteger();
        var lines = new java.util.AbstractList<StockLedger.IssueLine>() {
            @Override public int size() { return 1; }
            @Override public StockLedger.IssueLine get(int index) {
                if (index != 0) throw new IndexOutOfBoundsException(index);
                return new StockLedger.IssueLine("A-1", reads.incrementAndGet() == 1 ? 3 : 20);
            }
        };
        assertEquals(java.util.Map.of("A-1", 7L), ledger.issueBatch(lines));
        assertEquals(1, reads.get());
        assertEquals(7, ledger.quantity("A-1"));
    }

    @Test void receiptOverflowOnSecondSkuLeavesFirstSkuUntouched() {
        ledger.receive("A-1", 10);
        ledger.receive("B-2", Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> ledger.receiveBatch(java.util.List.of(
                new StockLedger.ReceiptLine("A-1", 5), new StockLedger.ReceiptLine("B-2", 1))));
        assertEquals(10, ledger.quantity("A-1"));
        assertEquals(Long.MAX_VALUE, ledger.quantity("B-2"));
        assertEquals(1, ledger.history("A-1").size());
        assertEquals(1, ledger.history("B-2").size());
    }

    @Test void orderValidationCombinesAliasesWithoutRecordingMovements() {
        ledger.receive("A-1", 10);
        ledger.receive("B-2", 8);
        ledger.validateIssueBatch(java.util.List.of(new StockLedger.IssueLine("a-1", 3),
                new StockLedger.IssueLine("A-1", 7), new StockLedger.IssueLine("B-2", 8)));
        assertEquals(10, ledger.quantity("A-1"));
        assertEquals(8, ledger.quantity("B-2"));
        assertEquals(1, ledger.history("A-1").size());
        assertEquals(1, ledger.history("B-2").size());
    }

    @Test void competingBatchesNeverPartiallyIssueStock() throws Exception {
        ledger.receive("A-1", 10);
        ledger.receive("B-2", 5);
        var lines = java.util.List.of(new StockLedger.IssueLine("A-1", 1),
                new StockLedger.IssueLine("B-2", 1));
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            var futures = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 20; i++) {
                futures.add(executor.submit(() -> {
                    try { ledger.issueBatch(lines); return true; }
                    catch (StockLedger.InsufficientStockException expected) { return false; }
                }));
            }
            int successes = 0;
            for (var future : futures) if (future.get(5, java.util.concurrent.TimeUnit.SECONDS)) successes++;
            assertEquals(5, successes);
        }
        assertEquals(5, ledger.quantity("A-1"));
        assertEquals(0, ledger.quantity("B-2"));
        assertEquals(6, ledger.history("A-1").size());
        assertEquals(6, ledger.history("B-2").size());
    }
}
