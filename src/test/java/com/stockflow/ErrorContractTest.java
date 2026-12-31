package com.stockflow;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Every error response has exactly status, error and message, served as application/json. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:error-contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password",
        "stockflow.security.warehouse-password=test-warehouse-password",
        "stockflow.security.sales-password=test-sales-password"
})
class ErrorContractTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @LocalServerPort
    private int port;

    @Test
    void unauthorized() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get("/api/v1/products/1"),
                get("/api/v1/warehouses/1/stocks/1"),
                post("/api/v1/orders"),
                get("/api/v1/orders"))) {
            expect(request, 401, "unauthorized", "Authentication required");
        }
    }

    @Test
    void forbidden() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                as("sales", post("/api/v1/categories")),
                as("sales", put("/api/v1/warehouses/1/stocks/1")),
                as("warehouse", post("/api/v1/orders")),
                as("sales", get("/api/v1/audit-events")))) {
            expect(request, 403, "forbidden", "Access denied");
        }
    }

    @Test
    void validationMessagesAreSorted() throws Exception {
        expect(json("admin", post("/api/v1/warehouses"), "{}"),
                400, "bad_request", "code: must not be blank; name: must not be blank");
        expect(json("warehouse", put("/api/v1/warehouses/1/stocks/1"), "{}"),
                400, "bad_request", "quantity: must not be null");
        expect(json("sales", post("/api/v1/orders"), "{\"warehouseId\":1,\"items\":[]}"),
                400, "bad_request", "items: must not be empty");
        expect(as("admin", get("/api/v1/orders?size=0")),
                400, "bad_request", "page must be 0 or more and size between 1 and 100");
    }

    @Test
    void malformedJson() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                json("admin", post("/api/v1/categories"), "{\"name\":"),
                json("warehouse", put("/api/v1/warehouses/1/stocks/1"), "{"),
                json("sales", post("/api/v1/orders"), "not json"))) {
            expect(request, 400, "bad_request", "Malformed request body");
        }
    }

    @Test
    void nonNumericIds() throws Exception {
        expect(as("admin", get("/api/v1/products/abc")), 400, "bad_request", "id: invalid value");
        expect(as("admin", get("/api/v1/warehouses/abc/stocks/1")),
                400, "bad_request", "warehouseId: invalid value");
        expect(as("admin", post("/api/v1/orders/abc/cancel")), 400, "bad_request", "id: invalid value");
        expect(as("admin", get("/api/v1/warehouses/abc/stocks")),
                400, "bad_request", "warehouseId: invalid value");
    }

    @Test
    void nullOrderLineIsRejected() throws Exception {
        expect(json("sales", post("/api/v1/orders"), "{\"warehouseId\":1,\"items\":[null]}"),
                400, "bad_request", "items[0]: must not be null");
    }

    @Test
    void fractionalQuantityIsRejected() throws Exception {
        expect(json("sales", post("/api/v1/orders"),
                        "{\"warehouseId\":1,\"items\":[{\"productId\":1,\"quantity\":2.9}]}"),
                400, "bad_request", "Malformed request body");
        expect(json("warehouse", put("/api/v1/warehouses/1/stocks/1"), "{\"quantity\":2.9}"),
                400, "bad_request", "Malformed request body");
    }

    @Test
    void notFound() throws Exception {
        expect(as("admin", get("/api/v1/products/999999")), 404, "not_found", "product not found: 999999");
        expect(as("admin", get("/api/v1/warehouses/999999/stocks/999999")),
                404, "not_found", "stock not found for product 999999 in warehouse 999999");
        expect(as("admin", post("/api/v1/orders/999999/cancel")), 404, "not_found", "order not found: 999999");
        expect(as("admin", get("/api/v1/warehouses/999999/stocks")),
                404, "not_found", "warehouse not found: 999999");
        expect(as("admin", get("/api/v1/no-such-route")), 404, "not_found", "Not Found");
    }

    // The panel API is read-only, so it has no conflict case.
    @Test
    void conflict() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        long categoryId = create("/api/v1/categories", "{\"name\":\"Errors " + unique + "\"}");
        String warehouse = "{\"code\":\"E-" + unique + "\",\"name\":\"Errors\"}";
        long warehouseId = create("/api/v1/warehouses", warehouse);
        long productId = create("/api/v1/products",
                "{\"sku\":\"E-" + unique + "\",\"name\":\"Errors\",\"categoryId\":" + categoryId + "}");
        String stock = "/api/v1/warehouses/" + warehouseId + "/stocks/" + productId;
        assertEquals(200, perform(json("admin", put(stock), "{\"quantity\":5}")).getStatus());
        String orderPrefix = "{\"warehouseId\":" + warehouseId + ",\"items\":[{\"productId\":" + productId
                + ",\"quantity\":";
        create("/api/v1/orders", orderPrefix + "3}]}");

        expect(json("admin", post("/api/v1/warehouses"), warehouse),
                409, "conflict", "warehouse code already exists: E-" + unique);
        expect(json("admin", put(stock), "{\"quantity\":1}"),
                409, "conflict", "on-hand quantity 1 is below reserved quantity 3");
        expect(json("admin", post("/api/v1/orders"), orderPrefix + "4}]}"),
                409, "conflict", "insufficient stock for product " + productId + ": available 2, requested 4");
    }

    @Test
    void otherStatusesUseTheirSnakeCaseName() throws Exception {
        expect(as("admin", post("/api/v1/categories")).contentType(MediaType.TEXT_PLAIN).content("x"),
                415, "unsupported_media_type", "Unsupported Media Type");
    }

    // A real port is needed: MockMvc does not perform the servlet error dispatch.
    @Test
    void firewallRejectionGoesThroughTheErrorController() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/products;rejected=1")).build();

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(request, HttpResponse.BodyHandlers.ofString());

        assertError(response.statusCode(), response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null),
                response.body(), 400, "bad_request", "Bad Request");
    }

    private void expect(MockHttpServletRequestBuilder request, int status, String error, String message)
            throws Exception {
        MockHttpServletResponse response = perform(request);
        assertError(response.getStatus(), response.getContentType(), response.getContentAsString(),
                status, error, message);
    }

    private void assertError(int actualStatus, String contentType, String body,
                             int status, String error, String message) throws Exception {
        assertEquals(status, actualStatus, body);
        assertTrue(contentType != null
                && MediaType.parseMediaType(contentType).equalsTypeAndSubtype(MediaType.APPLICATION_JSON),
                "content type was " + contentType);
        JsonNode json = objectMapper.readTree(body);
        List<String> fields = new ArrayList<>();
        json.fieldNames().forEachRemaining(fields::add);
        assertEquals(List.of("status", "error", "message"), fields);
        assertEquals(status, json.get("status").intValue());
        assertEquals(error, json.get("error").textValue());
        assertEquals(message, json.get("message").textValue());
    }

    private MockHttpServletResponse perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andReturn().getResponse();
    }

    private long create(String path, String body) throws Exception {
        MockHttpServletResponse response = perform(json("admin", post(path), body));
        assertEquals(201, response.getStatus(), response.getContentAsString());
        return objectMapper.readTree(response.getContentAsString()).get("id").longValue();
    }

    private static MockHttpServletRequestBuilder json(String user, MockHttpServletRequestBuilder request,
                                                      String body) {
        return as(user, request).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder as(String user, MockHttpServletRequestBuilder request) {
        String credentials = user + ":test-" + user + "-password";
        return request.header(HttpHeaders.AUTHORIZATION,
                "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
    }
}
