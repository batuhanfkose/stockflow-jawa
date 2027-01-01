package com.stockflow;

import com.stockflow.orders.OrderDtos.OrderLineRequest;
import com.stockflow.orders.OrderDtos.OrderResponse;
import com.stockflow.orders.OrderDtos.PlaceOrderRequest;
import com.stockflow.orders.OrderService;
import com.stockflow.panel.PanelDtos.AuditEventResponse;
import com.stockflow.panel.PanelDtos.PageResponse;
import com.stockflow.panel.PanelReadService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import jakarta.persistence.EntityManagerFactory;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.hibernate.SessionFactory;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Performance measurements on a real (embedded) PostgreSQL. Excluded from the normal build; see
 * docs/performance.md. Durations are only reported, never asserted.
 */
@Tag("perf")
@SpringBootTest(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "spring.jpa.properties.hibernate.session_factory.statement_inspector="
                + "com.stockflow.PerformanceMeasurementTest$SqlCapture",
        "logging.level.org.hibernate.engine.internal.StatisticalLoggingSessionEventListener=WARN"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PerformanceMeasurementTest {

    private static final Path REPORT_PATH = Path.of("target", "perf-results.md");

    private static final int ORDER_WARMUP = 30;
    private static final int ORDER_SAMPLES = 100;
    private static final int CONCURRENCY = 8;
    private static final int CONCURRENT_ITEMS = 10;
    private static final int CONCURRENT_WARMUP_ROUNDS = 10;
    private static final int CONCURRENT_ROUNDS = 50;
    private static final int SEARCH_PAGE_SIZE = 20;
    private static final int READ_WARMUP = 10;
    private static final int READ_SAMPLES = 50;
    private static final int AUDIT_ROWS = 200_000;
    private static final int AUDIT_PAGE_SIZE = 20;

    private static EmbeddedPostgres postgres;

    private final StringBuilder report = new StringBuilder();

    @Autowired
    private OrderService orderService;

    @Autowired
    private PanelReadService panelReads;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    // Only runs when this class is selected, so the normal build never starts PostgreSQL.
    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        try {
            // The library turns synchronous_commit off by default; measure durable commits instead.
            postgres = EmbeddedPostgres.builder()
                    .setServerConfig("fsync", "on")
                    .setServerConfig("synchronous_commit", "on")
                    .start();
        } catch (IOException ex) {
            throw new UncheckedIOException("could not start embedded PostgreSQL", ex);
        }
        registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @BeforeAll
    void describeEnvironment() {
        line("# StockFlow performance results");
        line("");
        line("- Run at: " + Instant.now());
        line("- CPUs available to the JVM: " + Runtime.getRuntime().availableProcessors());
        line("- Java: " + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")");
        line("- OS: " + System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " " + System.getProperty("os.arch"));
        line("- PostgreSQL: " + jdbc.queryForObject("SELECT version()", String.class));
        for (String setting : List.of("fsync", "synchronous_commit", "shared_buffers", "work_mem")) {
            line("- " + setting + ": " + jdbc.queryForObject("SELECT current_setting(?)", String.class, setting));
        }
    }

    @AfterAll
    void writeReport() throws IOException {
        Files.createDirectories(REPORT_PATH.getParent());
        Files.writeString(REPORT_PATH, report.toString(), StandardCharsets.UTF_8);
    }

    @Test
    @Order(1)
    void orderCreation() {
        long warehouseId = createWarehouse("PERF-ORDER");
        List<Long> productIds = createStockedProducts(warehouseId, "ORD", 100);
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        line("");
        line("## 1. Order creation (single thread)");
        line("");
        line(ORDER_WARMUP + " warm-up and " + ORDER_SAMPLES + " measured orders per size, no Idempotency-Key. "
                + "The statement count is Hibernate's prepared statement count for one order; "
                + "JdbcTemplate statements (the audit insert) are not included.");
        line("");
        line("| Items | Median ms | p95 ms | Hibernate prepared statements (min-max) |");
        line("|---:|---:|---:|---:|");

        asActor(() -> {
            for (int items : new int[] {1, 10, 100}) {
                PlaceOrderRequest request = orderRequest(warehouseId, productIds.subList(0, items));
                long reservedBefore = reservedTotal(warehouseId);
                for (int i = 0; i < ORDER_WARMUP; i++) {
                    orderService.placeOrder(request);
                }

                long[] nanos = new long[ORDER_SAMPLES];
                long minStatements = Long.MAX_VALUE;
                long maxStatements = 0;
                for (int i = 0; i < ORDER_SAMPLES; i++) {
                    long statementsBefore = statistics.getPrepareStatementCount();
                    long start = System.nanoTime();
                    OrderResponse response = orderService.placeOrder(request);
                    nanos[i] = System.nanoTime() - start;
                    long statements = statistics.getPrepareStatementCount() - statementsBefore;
                    minStatements = Math.min(minStatements, statements);
                    maxStatements = Math.max(maxStatements, statements);
                    assertEquals("RESERVED", response.status());
                    assertEquals(items, response.items().size());
                }

                assertTrue(minStatements > 0, "Hibernate statistics must be enabled");
                assertEquals(reservedBefore + (long) (ORDER_WARMUP + ORDER_SAMPLES) * items,
                        reservedTotal(warehouseId));
                line("| " + items + " | " + ms(median(nanos)) + " | " + ms(p95(nanos)) + " | "
                        + minStatements + "-" + maxStatements + " |");
            }
            return null;
        });
    }

    @Test
    @Order(2)
    void concurrentOrdersOnTheSameProducts() throws Exception {
        long warehouseId = createWarehouse("PERF-CONCURRENT");
        List<Long> productIds = createStockedProducts(warehouseId, "CON", CONCURRENT_ITEMS);
        PlaceOrderRequest request = orderRequest(warehouseId, productIds);

        long[] orderNanos = new long[CONCURRENCY * CONCURRENT_ROUNDS];
        long[] roundNanos = new long[CONCURRENT_ROUNDS];
        try (ExecutorService executor = Executors.newFixedThreadPool(CONCURRENCY)) {
            for (int round = 0; round < CONCURRENT_WARMUP_ROUNDS; round++) {
                runRound(executor, request, new long[CONCURRENCY]);
            }
            for (int round = 0; round < CONCURRENT_ROUNDS; round++) {
                long[] latencies = new long[CONCURRENCY];
                roundNanos[round] = runRound(executor, request, latencies);
                System.arraycopy(latencies, 0, orderNanos, round * CONCURRENCY, CONCURRENCY);
            }
        }

        long orders = (long) CONCURRENCY * (CONCURRENT_WARMUP_ROUNDS + CONCURRENT_ROUNDS);
        assertEquals(orders, jdbc.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE warehouse_id = ?", Long.class, warehouseId));
        assertEquals(orders * CONCURRENT_ITEMS, reservedTotal(warehouseId));

        line("");
        line("## 2. " + CONCURRENCY + " concurrent orders on the same products");
        line("");
        line("Each order has the same " + CONCURRENT_ITEMS + " products. " + CONCURRENT_WARMUP_ROUNDS
                + " warm-up and " + CONCURRENT_ROUNDS + " measured rounds; one round releases "
                + CONCURRENCY + " orders at once.");
        line("");
        line("| Measurement | Median ms | p95 ms |");
        line("|---|---:|---:|");
        line("| Latency per order | " + ms(median(orderNanos)) + " | " + ms(p95(orderNanos)) + " |");
        line("| Time for one round of " + CONCURRENCY + " | " + ms(median(roundNanos)) + " | "
                + ms(p95(roundNanos)) + " |");
        line("");
        line("Total time of the measured rounds: " + ms(Arrays.stream(roundNanos).sum()) + " ms for "
                + CONCURRENCY * CONCURRENT_ROUNDS + " orders.");
    }

    @Test
    @Order(3)
    void productSearch() {
        long categoryId = createCategory("Search");
        line("");
        line("## 3. Product search");
        line("");
        line("`PanelReadService.products`, first page of " + SEARCH_PAGE_SIZE + ". The plans are for the SQL "
                + "Hibernate generated for that call, run with the same parameters. Product counts are the "
                + "search data set; the table also holds the products of the measurements above.");

        int existing = 0;
        for (int size : new int[] {10_000, 200_000}) {
            jdbc.update("INSERT INTO products (sku, name, category_id) "
                    + "SELECT 'PRF-' || g, CASE WHEN g % 1000 = 0 THEN 'Urun nadir ' ELSE 'Urun ' END "
                    + "|| md5(g::text), ? FROM generate_series(?, ?) g", categoryId, existing + 1, size);
            existing = size;
            jdbc.execute("VACUUM ANALYZE products");

            measureSearch(size, "urun", size);
            measureSearch(size, "nadir", size / 1000);
            measureSearch(size, "eslesmeyen", 0);
        }
    }

    @Test
    @Order(4)
    void auditEventPages() {
        jdbc.update("INSERT INTO audit_events (event_type, actor, resource_type, resource_id, occurred_at) "
                + "SELECT 'ORDER_CREATED', 'perf', 'ORDER', g::text, now() FROM generate_series(1, ?) g",
                AUDIT_ROWS);
        jdbc.execute("VACUUM ANALYZE audit_events");

        long total = jdbc.queryForObject("SELECT COUNT(*) FROM audit_events", Long.class);
        long newest = jdbc.queryForObject("SELECT MAX(id) FROM audit_events", Long.class);
        long oldest = jdbc.queryForObject("SELECT MIN(id) FROM audit_events", Long.class);
        int lastPage = Math.toIntExact((total - 1) / AUDIT_PAGE_SIZE);

        line("");
        line("## 4. Audit event list");
        line("");
        line("`PanelReadService.auditEvents` (count and page query) over " + total + " rows, page size "
                + AUDIT_PAGE_SIZE + ". " + READ_WARMUP + " warm-up and " + READ_SAMPLES + " measured calls.");
        line("");
        line("| Page | Offset | Median ms | p95 ms |");
        line("|---:|---:|---:|---:|");

        for (int pageNumber : new int[] {0, lastPage}) {
            PageRequest page = PageRequest.of(pageNumber, AUDIT_PAGE_SIZE);
            PageResponse<AuditEventResponse> result = panelReads.auditEvents(page);
            assertEquals(total, result.totalElements());
            if (pageNumber == 0) {
                assertEquals(AUDIT_PAGE_SIZE, result.items().size());
                assertEquals(newest, result.items().getFirst().id());
            } else {
                assertEquals(total - page.getOffset(), result.items().size());
                assertEquals(oldest, result.items().getLast().id());
            }

            long[] nanos = time(() -> panelReads.auditEvents(page));
            line("| " + pageNumber + " | " + page.getOffset() + " | " + ms(median(nanos)) + " | "
                    + ms(p95(nanos)) + " |");
        }
    }

    private void measureSearch(int size, String term, long expectedMatches) {
        PageRequest page = PageRequest.of(0, SEARCH_PAGE_SIZE);

        SqlCapture.start();
        PageResponse<?> result = panelReads.products(term, page);
        List<String> statements = SqlCapture.stop();
        assertEquals(expectedMatches, result.totalElements());
        assertEquals(Math.min(expectedMatches, SEARCH_PAGE_SIZE), result.items().size());

        long[] nanos = time(() -> panelReads.products(term, page));

        line("");
        line("### " + size + " products, q=`" + term + "` (" + expectedMatches + " matches)");
        line("");
        line("Service call: median " + ms(median(nanos)) + " ms, p95 " + ms(p95(nanos)) + " ms.");
        // Spring Data skips the count query when the first page already holds every match.
        for (String sql : statements) {
            explain(sql, "%" + term + "%");
        }
    }

    // Both search queries take the pattern twice; anything after that is the page limit.
    private void explain(String sql, String pattern) {
        int parameters = (int) sql.chars().filter(c -> c == '?').count();
        assertTrue(parameters == 2 || parameters == 3, "unexpected search SQL: " + sql);
        List<Object> args = new ArrayList<>(List.of(pattern, pattern));
        if (parameters == 3) {
            args.add(SEARCH_PAGE_SIZE);
        }
        List<String> plan = jdbc.queryForList("EXPLAIN (ANALYZE, BUFFERS) " + sql, String.class, args.toArray());
        line("");
        line("```");
        line(sql);
        line("");
        plan.forEach(this::line);
        line("```");
    }

    /** Releases all orders together and returns the time until the last one finished. */
    private long runRound(ExecutorService executor, PlaceOrderRequest request, long[] latencies)
            throws Exception {
        CountDownLatch ready = new CountDownLatch(CONCURRENCY);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<OrderResponse>> futures = new ArrayList<>();
        for (int i = 0; i < CONCURRENCY; i++) {
            int worker = i;
            futures.add(executor.submit(() -> asActor(() -> {
                ready.countDown();
                await(start);
                long begin = System.nanoTime();
                OrderResponse response = orderService.placeOrder(request);
                latencies[worker] = System.nanoTime() - begin;
                return response;
            })));
        }
        await(ready);
        long begin = System.nanoTime();
        start.countDown();
        for (Future<OrderResponse> future : futures) {
            assertEquals("RESERVED", future.get(60, TimeUnit.SECONDS).status());
        }
        return System.nanoTime() - begin;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for the round to start");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    // AuditRecorder refuses to write without an authenticated actor; the context is per thread.
    private static <T> T asActor(Supplier<T> work) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("perf", null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            return work.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private long createWarehouse(String code) {
        return jdbc.queryForObject("INSERT INTO warehouses (code, name) VALUES (?, ?) RETURNING id",
                Long.class, code, code);
    }

    private long createCategory(String name) {
        return jdbc.queryForObject("INSERT INTO categories (name) VALUES (?) RETURNING id", Long.class, name);
    }

    private List<Long> createStockedProducts(long warehouseId, String prefix, int count) {
        long categoryId = createCategory(prefix);
        List<Long> productIds = jdbc.queryForList("INSERT INTO products (sku, name, category_id) "
                        + "SELECT ? || '-' || g, 'Order item ' || g, ? FROM generate_series(1, ?) g RETURNING id",
                Long.class, prefix, categoryId, count);
        for (Long productId : productIds) {
            jdbc.update("INSERT INTO stocks (warehouse_id, product_id, on_hand_quantity, reserved_quantity) "
                    + "VALUES (?, ?, 1000000, 0)", warehouseId, productId);
        }
        jdbc.execute("ANALYZE");
        return productIds;
    }

    private long reservedTotal(long warehouseId) {
        return jdbc.queryForObject("SELECT COALESCE(SUM(reserved_quantity), 0) FROM stocks WHERE warehouse_id = ?",
                Long.class, warehouseId);
    }

    private static PlaceOrderRequest orderRequest(long warehouseId, List<Long> productIds) {
        return new PlaceOrderRequest(warehouseId,
                productIds.stream().map(id -> new OrderLineRequest(id, 1)).toList());
    }

    private static long[] time(Runnable call) {
        for (int i = 0; i < READ_WARMUP; i++) {
            call.run();
        }
        long[] nanos = new long[READ_SAMPLES];
        for (int i = 0; i < READ_SAMPLES; i++) {
            long start = System.nanoTime();
            call.run();
            nanos[i] = System.nanoTime() - start;
        }
        return nanos;
    }

    private static long median(long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        int middle = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
    }

    // Nearest-rank percentile.
    private static long p95(long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return sorted[(int) Math.ceil(0.95 * sorted.length) - 1];
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.2f", nanos / 1_000_000.0);
    }

    private void line(String text) {
        report.append(text).append('\n');
    }

    /** Records the SQL Hibernate prepares between {@link #start()} and {@link #stop()}. */
    public static class SqlCapture implements StatementInspector {

        private static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();
        private static volatile boolean capturing;

        static void start() {
            STATEMENTS.clear();
            capturing = true;
        }

        static List<String> stop() {
            capturing = false;
            return List.copyOf(STATEMENTS);
        }

        @Override
        public String inspect(String sql) {
            if (capturing) {
                STATEMENTS.add(sql);
            }
            return sql;
        }
    }
}
