package com.stockflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:panel-contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password",
        "stockflow.security.warehouse-password=test-warehouse-password",
        "stockflow.security.sales-password=test-sales-password"
})
class PanelContractTest {
    private static final List<String> USERS = List.of("admin", "warehouse", "sales");
    private static final String API_CSP = "default-src 'none'; frame-ancestors 'none'";
    private static final String PANEL_CSP = "default-src 'none'; script-src 'self'; style-src 'self'; "
            + "img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void listsReturnCreatedDataWithExactFields() throws Exception {
        Fixture fixture = createFixture();

        JsonNode category = last(read("/api/v1/categories?size=100", "sales"));
        assertFields(category, "id", "name");
        assertEquals(fixture.categoryId, category.get("id").longValue());

        JsonNode product = last(read("/api/v1/products?size=100", "sales"));
        assertFields(product, "id", "sku", "name", "categoryId");
        assertEquals(fixture.productId, product.get("id").longValue());
        assertEquals(fixture.categoryId, product.get("categoryId").longValue());

        JsonNode warehouse = last(read("/api/v1/warehouses?size=100", "warehouse"));
        assertFields(warehouse, "id", "code", "name");
        assertEquals(fixture.warehouseId, warehouse.get("id").longValue());

        JsonNode stocks = read("/api/v1/warehouses/" + fixture.warehouseId + "/stocks", "warehouse");
        assertEquals(1, stocks.get("totalElements").intValue());
        JsonNode stock = stocks.get("items").get(0);
        assertFields(stock, "productId", "sku", "name", "onHand", "reserved", "available");
        assertEquals(fixture.productId, stock.get("productId").longValue());
        assertEquals(10, stock.get("onHand").intValue());
        assertEquals(3, stock.get("reserved").intValue());
        assertEquals(7, stock.get("available").intValue());
    }

    @Test
    void ordersAndAuditEventsAreNewestFirst() throws Exception {
        Fixture fixture = createFixture();
        long newerOrderId = create("/api/v1/orders", "sales", orderBody(fixture, 1));

        JsonNode orders = read("/api/v1/orders?size=2", "sales").get("items");
        assertEquals(newerOrderId, orders.get(0).get("id").longValue());
        assertEquals(fixture.orderId, orders.get(1).get("id").longValue());
        assertFields(orders.get(0), "id", "warehouseId", "status", "items");
        assertEquals("RESERVED", orders.get(0).get("status").textValue());
        assertFields(orders.get(0).get("items").get(0), "productId", "quantity");

        JsonNode event = read("/api/v1/audit-events?size=1", "admin").get("items").get(0);
        assertFields(event, "id", "eventType", "actor", "resourceType", "resourceId", "occurredAt");
        assertEquals("ORDER_CREATED", event.get("eventType").textValue());
        assertEquals("sales", event.get("actor").textValue());
        assertEquals("ORDER", event.get("resourceType").textValue());
        assertEquals(Long.toString(newerOrderId), event.get("resourceId").textValue());
        assertNotNull(Instant.parse(event.get("occurredAt").textValue()));
    }

    @Test
    void pageSizeIsBounded() throws Exception {
        create("/api/v1/categories", "admin", "{\"name\":\"Paging A\"}");
        create("/api/v1/categories", "admin", "{\"name\":\"Paging B\"}");

        JsonNode defaults = read("/api/v1/categories", "admin");
        assertFields(defaults, "items", "page", "size", "totalElements", "totalPages");
        assertEquals(20, defaults.get("size").intValue());

        JsonNode second = read("/api/v1/categories?page=1&size=1", "admin");
        assertEquals(1, second.get("page").intValue());
        assertEquals(1, second.get("items").size());
        assertEquals(second.get("totalElements").longValue(), second.get("totalPages").longValue());

        for (String path : List.of("/api/v1/categories", "/api/v1/products", "/api/v1/warehouses",
                "/api/v1/orders", "/api/v1/audit-events")) {
            for (String query : List.of("size=101", "size=0", "page=-1", "page=2147483647&size=100")) {
                mockMvc.perform(get(path + "?" + query).header(HttpHeaders.AUTHORIZATION, basic("admin")))
                        .andExpect(status().isBadRequest());
            }
        }
    }

    @Test
    void productSearchIsLiteralCaseInsensitiveAndPaged() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        long categoryId = create("/api/v1/categories", "admin", "{\"name\":\"Search " + unique + "\"}");
        long percent = createProduct(categoryId, "Q-" + unique + "-A", "Fifty% " + unique);
        long underscore = createProduct(categoryId, "Q-" + unique + "-B", "Under_score " + unique);
        long plain = createProduct(categoryId, "Q-" + unique + "-C", "Plain " + unique);

        assertEquals(List.of(percent), ids(search("%", 0, 100)));
        assertEquals(List.of(underscore), ids(search("_", 0, 100)));
        assertEquals(List.of(), ids(search("!", 0, 100)));
        assertEquals(List.of(percent, underscore, plain), ids(search("q-" + unique, 0, 100)));
        assertEquals(List.of(plain), ids(search("PLAIN " + unique, 0, 100)));

        JsonNode second = search(unique, 1, 2);
        assertEquals(3, second.get("totalElements").intValue());
        assertEquals(List.of(plain), ids(second));

        mockMvc.perform(get("/api/v1/products").param("q", "x".repeat(65))
                        .header(HttpHeaders.AUTHORIZATION, basic("sales")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void productSearchRejectsNulCharacterWithBadRequestBody() throws Exception {
        var response = mockMvc.perform(get("/api/v1/products").param("q", String.valueOf((char) 0))
                        .header(HttpHeaders.AUTHORIZATION, basic("sales")))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse();
        JsonNode error = objectMapper.readTree(response.getContentAsString());
        assertEquals(List.of("status", "error", "message"), fieldNames(error));
        assertEquals(400, error.get("status").intValue());
        assertEquals("bad_request", error.get("error").textValue());
        assertEquals("q must not contain a NUL character", error.get("message").textValue());
    }

    @Test
    void stockListCanBeFilteredByProduct() throws Exception {
        Fixture fixture = createFixture();
        String stocks = "/api/v1/warehouses/" + fixture.warehouseId + "/stocks?productId=";

        JsonNode match = read(stocks + fixture.productId, "warehouse");
        assertEquals(1, match.get("totalElements").intValue());
        assertEquals(10, match.get("items").get(0).get("onHand").intValue());
        assertEquals(0, read(stocks + "999999", "warehouse").get("totalElements").intValue());
    }

    @Test
    void stocksOfUnknownWarehouseReturnNotFound() throws Exception {
        mockMvc.perform(get("/api/v1/warehouses/999999/stocks")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin")))
                .andExpect(status().isNotFound());
    }

    @Test
    void readsRequireAuthenticationAndAuditEventsRequireAdmin() throws Exception {
        for (String path : List.of("/api/v1/categories", "/api/v1/products", "/api/v1/warehouses",
                "/api/v1/warehouses/1/stocks", "/api/v1/orders", "/api/v1/audit-events", "/api/v1/me")) {
            mockMvc.perform(get(path))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Basic")));
        }
        for (String user : USERS) {
            for (String path : List.of("/api/v1/categories", "/api/v1/products", "/api/v1/warehouses",
                    "/api/v1/orders", "/api/v1/me")) {
                mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, basic(user)))
                        .andExpect(status().isOk())
                        .andExpect(header().string("Content-Security-Policy", API_CSP));
            }
        }
        for (String user : List.of("warehouse", "sales")) {
            mockMvc.perform(get("/api/v1/audit-events").header(HttpHeaders.AUTHORIZATION, basic(user)))
                    .andExpect(status().isForbidden());
        }
    }

    @Test
    void meReturnsUsernameAndRoles() throws Exception {
        for (String user : USERS) {
            JsonNode me = read("/api/v1/me", user);
            assertFields(me, "username", "roles");
            assertEquals(user, me.get("username").textValue());
            assertEquals(1, me.get("roles").size());
            assertEquals(user.toUpperCase(), me.get("roles").get(0).textValue());
        }
    }

    @Test
    void onlyAdminPanelAssetsAreAnonymousAndCarrySelfOnlyCsp() throws Exception {
        mockMvc.perform(get("/admin/contract-fixture.js"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Security-Policy", PANEL_CSP));
        mockMvc.perform(post("/admin/contract-fixture.js"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/administrator"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Content-Security-Policy", API_CSP));
    }

    @Test
    void browserWriteNeedsTheCsrfCookieEchoedInTheHeader() throws Exception {
        Cookie token = mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, basic("admin")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie("XSRF-TOKEN");
        assertNotNull(token);

        // CSRF is checked before Basic authentication runs, so the rejection is a 401, not a 403.
        mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .header(HttpHeaders.ORIGIN, "http://localhost")
                        .cookie(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Browser Category\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin"))
                        .header(HttpHeaders.ORIGIN, "http://localhost")
                        .header("X-XSRF-TOKEN", token.getValue())
                        .cookie(token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Browser Category\"}"))
                .andExpect(status().isCreated());
    }

    /** A product with 10 units on hand in a new warehouse, 3 of them reserved by one order. */
    private Fixture createFixture() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        long categoryId = create("/api/v1/categories", "admin", "{\"name\":\"Panel " + unique + "\"}");
        long warehouseId = create("/api/v1/warehouses", "admin",
                "{\"code\":\"P-" + unique + "\",\"name\":\"Panel warehouse\"}");
        long productId = create("/api/v1/products", "admin",
                "{\"sku\":\"P-" + unique + "\",\"name\":\"Panel product\",\"categoryId\":" + categoryId + "}");
        mockMvc.perform(put("/api/v1/warehouses/{warehouseId}/stocks/{productId}", warehouseId, productId)
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":10}"))
                .andExpect(status().isOk());
        Fixture withoutOrder = new Fixture(categoryId, warehouseId, productId, 0);
        long orderId = create("/api/v1/orders", "sales", orderBody(withoutOrder, 3));
        return new Fixture(categoryId, warehouseId, productId, orderId);
    }

    private long createProduct(long categoryId, String sku, String name) throws Exception {
        return create("/api/v1/products", "admin",
                "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"categoryId\":" + categoryId + "}");
    }

    private JsonNode search(String query, int page, int size) throws Exception {
        return objectMapper.readTree(mockMvc.perform(get("/api/v1/products")
                        .param("q", query)
                        .param("page", Integer.toString(page))
                        .param("size", Integer.toString(size))
                        .header(HttpHeaders.AUTHORIZATION, basic("sales")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static List<Long> ids(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("id").longValue()));
        return ids;
    }

    private static String orderBody(Fixture fixture, int quantity) {
        return "{\"warehouseId\":" + fixture.warehouseId + ",\"items\":[{\"productId\":" + fixture.productId
                + ",\"quantity\":" + quantity + "}]}";
    }

    private long create(String path, String user, String body) throws Exception {
        String response = mockMvc.perform(post(path)
                        .header(HttpHeaders.AUTHORIZATION, basic(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("id").longValue();
    }

    private JsonNode read(String path, String user) throws Exception {
        return objectMapper.readTree(mockMvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, basic(user)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static JsonNode last(JsonNode page) {
        JsonNode items = page.get("items");
        return items.get(items.size() - 1);
    }

    private static void assertFields(JsonNode node, String... expected) {
        assertEquals(List.of(expected), fieldNames(node));
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static String basic(String user) {
        String credentials = user + ":test-" + user + "-password";
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

    private record Fixture(long categoryId, long warehouseId, long productId, long orderId) {
    }
}
