package com.stockflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:audit-fixes-contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password",
        "stockflow.security.warehouse-password=test-warehouse-password",
        "stockflow.security.sales-password=test-sales-password"
})
class AuditFixesContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void stockExpectedOnHandConflictIsAtomicAndAuditedWithOldAndNewQuantity() throws Exception {
        Fixture fixture = createFixture("Stock Conflict");

        mockMvc.perform(put(stockUrl(fixture))
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":0,\"expectedOnHand\":0}"))
                .andExpect(status().isOk());

        long stockAuditsBefore = stockAuditCount();
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        int first;
        int second;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = executor.submit(() ->
                    putStockWhenReleased(fixture, 15, 0, ready, start));
            Future<Integer> two = executor.submit(() ->
                    putStockWhenReleased(fixture, 13, 0, ready, start));

            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            first = one.get(10, TimeUnit.SECONDS);
            second = two.get(10, TimeUnit.SECONDS);
        }

        assertEquals(1, (first == 200 ? 1 : 0) + (second == 200 ? 1 : 0));
        assertEquals(1, (first == 409 ? 1 : 0) + (second == 409 ? 1 : 0));
        assertEquals(stockAuditsBefore + 1, stockAuditCount());

        String oldColumn = findAuditQuantityColumn("old_quantity", "previous_quantity",
                "old_on_hand", "previous_on_hand");
        String newColumn = findAuditQuantityColumn("new_quantity", "next_quantity",
                "new_on_hand", "current_quantity");
        assertTrue(oldColumn != null, "audit_events must contain the old quantity");
        assertTrue(newColumn != null, "audit_events must contain the new quantity");
        Map<String, Object> auditRow = jdbcTemplate.queryForMap(
                "SELECT " + oldColumn + ", " + newColumn + " FROM audit_events "
                        + "WHERE event_type = 'STOCK_CHANGED' ORDER BY id DESC LIMIT 1");
        MapRow audit = new MapRow(((Number) valueForColumn(auditRow, oldColumn)).intValue(),
                ((Number) valueForColumn(auditRow, newColumn)).intValue());
        assertEquals(0, audit.oldQuantity());
        assertTrue(audit.newQuantity() == 13 || audit.newQuantity() == 15);

        mockMvc.perform(put(stockUrl(fixture))
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":-1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void idempotencyReturnsSameOrderAndAllowsRetryAfterStockFailure() throws Exception {
        Fixture fixture = createFixture("Idempotency");
        String key = "order-" + UUID.randomUUID();
        String body = orderBody(fixture, 1);

        mockMvc.perform(put(stockUrl(fixture))
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":5}"))
                .andExpect(status().isOk());

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        int firstStatus;
        int secondStatus;
        long orderAuditBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'ORDER_CREATED'", Long.class);
        long orderCountBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders", Long.class);
        String concurrentKey = "concurrent-" + UUID.randomUUID();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<Integer> one = executor.submit(() ->
                    postOrderWhenReleased(fixture, body, concurrentKey, ready, start));
            Future<Integer> two = executor.submit(() ->
                    postOrderWhenReleased(fixture, body, concurrentKey, ready, start));
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            firstStatus = one.get(10, TimeUnit.SECONDS);
            secondStatus = two.get(10, TimeUnit.SECONDS);
        }
        assertEquals(201, firstStatus);
        assertEquals(201, secondStatus);
        assertEquals(orderCountBefore + 1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders", Long.class));
        assertEquals(orderAuditBefore + 1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'ORDER_CREATED'", Long.class));

        MvcResult first = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        long firstOrderId = numericId(first);
        long firstKeyOrderCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE warehouse_id = ?",
                Long.class, fixture.warehouseId());

        MvcResult repeated = mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn();
        assertEquals(firstOrderId, numericId(repeated));
        assertEquals(firstKeyOrderCount, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM orders WHERE warehouse_id = ?",
                Long.class, fixture.warehouseId()));

        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody(fixture, 2)))
                .andExpect(status().isConflict());

        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", "x".repeat(65))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());

        Fixture lowStock = createFixture("Idempotency Retry");
        mockMvc.perform(put(stockUrl(lowStock))
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":1}"))
                .andExpect(status().isOk());
        String retryKey = "retry-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", retryKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody(lowStock, 2)))
                .andExpect(status().isConflict());

        mockMvc.perform(put(stockUrl(lowStock))
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":3}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", retryKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderBody(lowStock, 2)))
                .andExpect(status().isCreated());
    }

    @Test
    void productSearchEscapesLikeMetacharactersAndKeepsPagination() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MvcResult category = mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Search Category " + suffix + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long categoryId = numericId(category);
        MvcResult warehouse = mockMvc.perform(post("/api/v1/warehouses")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SW-" + suffix + "\",\"name\":\"Search Warehouse\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long warehouseId = numericId(warehouse);

        long lastProductId = 0;
        for (int i = 1; i <= 1001; i++) {
            MvcResult product = mockMvc.perform(post("/api/v1/products")
                            .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"sku\":\"SKU-" + suffix + "-" + i
                                    + "\",\"name\":\"Search product " + i + "\",\"categoryId\":"
                                    + categoryId + "}"))
                    .andExpect(status().isCreated())
                    .andReturn();
            lastProductId = numericId(product);
        }
        final long searchedId = lastProductId;

        mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .param("q", "SKU-" + suffix + "-1001")
                        .param("size", "100"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    JsonNode page = objectMapper.readTree(result.getResponse().getContentAsString());
                    assertEquals(searchedId, page.get("items").get(0).get("id").longValue());
                });

        mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .param("q", "x".repeat(65)))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .param("q", "%"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    JsonNode page = objectMapper.readTree(result.getResponse().getContentAsString());
                    assertEquals(0, page.get("totalElements").intValue());
                });
        mockMvc.perform(get("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .param("q", "_"))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    JsonNode page = objectMapper.readTree(result.getResponse().getContentAsString());
                    assertEquals(0, page.get("totalElements").intValue());
                });

        mockMvc.perform(put("/api/v1/warehouses/{warehouseId}/stocks/{productId}",
                        warehouseId, lastProductId)
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":5}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"warehouseId\":" + warehouseId + ",\"items\":["
                                + "{\"productId\":" + lastProductId + ",\"quantity\":1}]}"))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/warehouses/{warehouseId}/stocks", warehouseId)
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .param("productId", Long.toString(lastProductId)))
                .andExpect(status().isOk())
                .andExpect(result -> {
                    JsonNode page = objectMapper.readTree(result.getResponse().getContentAsString());
                    assertEquals(1, page.get("items").size());
                    assertEquals(searchedId, page.get("items").get(0).get("productId").longValue());
                });
    }

    private int postOrderWhenReleased(Fixture fixture, String body, String key,
                                      CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("timed out waiting to start order");
        }
        return mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales"))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private int putStockWhenReleased(Fixture fixture, int quantity, int expected,
                                     CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("timed out waiting to start stock update");
        }
        return mockMvc.perform(put(stockUrl(fixture))
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":" + quantity + ",\"expectedOnHand\":" + expected + "}"))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private Fixture createFixture(String name) throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MvcResult category = mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + " " + suffix + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long categoryId = numericId(category);

        MvcResult warehouse = mockMvc.perform(post("/api/v1/warehouses")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"AF-" + suffix + "\",\"name\":\"" + name + " Warehouse\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long warehouseId = numericId(warehouse);

        MvcResult product = mockMvc.perform(post("/api/v1/products")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"AF-SKU-" + suffix + "\",\"name\":\"" + name
                                + " Product\",\"categoryId\":" + categoryId + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        long productId = numericId(product);
        return new Fixture(warehouseId, productId);
    }

    private long stockAuditCount() {
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_events WHERE event_type = 'STOCK_CHANGED'", Long.class);
    }

    private String findAuditQuantityColumn(String... candidates) {
        for (String column : jdbcTemplate.queryForList(
                "SELECT lower(column_name) FROM information_schema.columns "
                        + "WHERE lower(table_name) = 'audit_events'",
                String.class)) {
            for (String candidate : candidates) {
                if (candidate.equalsIgnoreCase(column)) {
                    return column;
                }
            }
        }
        return null;
    }

    private static Object valueForColumn(Map<String, Object> row, String column) {
        for (Map.Entry<String, Object> entry : row.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(column)) {
                return entry.getValue();
            }
        }
        throw new AssertionError("missing audit quantity column: " + column);
    }

    private long numericId(MvcResult result) throws Exception {
        JsonNode id = objectMapper.readTree(result.getResponse().getContentAsString()).get("id");
        assertTrue(id != null && id.isIntegralNumber());
        return id.longValue();
    }

    private String stockUrl(Fixture fixture) {
        return "/api/v1/warehouses/" + fixture.warehouseId() + "/stocks/" + fixture.productId();
    }

    private String orderBody(Fixture fixture, int quantity) {
        return "{\"warehouseId\":" + fixture.warehouseId() + ",\"items\":["
                + "{\"productId\":" + fixture.productId() + ",\"quantity\":" + quantity + "}]}";
    }

    private static String basic(String user) {
        String credentials = user + ":test-" + user + "-password";
        return "Basic " + Base64.getEncoder()
                .encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private record Fixture(long warehouseId, long productId) {
    }

    private record MapRow(int oldQuantity, int newQuantity) {
    }
}
