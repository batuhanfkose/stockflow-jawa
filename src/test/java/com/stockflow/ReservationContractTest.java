package com.stockflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcBuilderCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:reservation;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password"
})
class ReservationContractTest {
    @TestConfiguration
    static class AdminRequests {
        // Every request authenticates as the admin test account through the real security filters.
        @Bean
        MockMvcBuilderCustomizer authenticateAsAdmin() {
            String token = Base64.getEncoder()
                    .encodeToString("admin:test-admin-password".getBytes(StandardCharsets.UTF_8));
            return builder -> builder.defaultRequest(get("/").header(HttpHeaders.AUTHORIZATION, "Basic " + token));
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void concurrentBuyersCannotReserveMoreThanAvailableStock() throws Exception {
        ResourceIds ids = createStockedProduct();

        int firstStatus;
        int secondStatus;
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<Integer> first = executor.submit(() -> placeOrderWhenReleased(ids, ready, start));
            Future<Integer> second = executor.submit(() -> placeOrderWhenReleased(ids, ready, start));

            boolean buyersReady = ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            assertTrue(buyersReady, "both buyers should be ready");
            firstStatus = first.get(10, TimeUnit.SECONDS);
            secondStatus = second.get(10, TimeUnit.SECONDS);
        }

        assertEquals(1, (firstStatus == 201 ? 1 : 0) + (secondStatus == 201 ? 1 : 0),
                "exactly one buyer should reserve the stock");
        assertEquals(1, (firstStatus == 409 ? 1 : 0) + (secondStatus == 409 ? 1 : 0),
                "the other buyer should receive insufficient-stock conflict");
        assertAvailable(ids, 1);
    }

    @Test
    void cancellingAnOrderTwiceRestoresStockOnlyOnce() throws Exception {
        ResourceIds ids = createStockedProduct();
        MvcResult order = mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderJson(ids, 3)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
        long orderId = numericId(order);

        assertAvailable(ids, 2);

        mockMvc.perform(post("/api/v1/orders/{id}/cancel", orderId))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/orders/{id}/cancel", orderId))
                .andExpect(status().isOk());

        assertAvailable(ids, 5);
    }

    private int placeOrderWhenReleased(ResourceIds ids, CountDownLatch ready, CountDownLatch start)
            throws Exception {
        ready.countDown();
        if (!start.await(10, TimeUnit.SECONDS)) {
            throw new IllegalStateException("timed out waiting for concurrent buyers to start");
        }
        return mockMvc.perform(post("/api/v1/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(orderJson(ids, 4)))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    private ResourceIds createStockedProduct() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MvcResult category = mockMvc.perform(post("/api/v1/categories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Reservation Category " + suffix + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long categoryId = numericId(category);

        MvcResult warehouse = mockMvc.perform(post("/api/v1/warehouses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"RT-WH-" + suffix + "\",\"name\":\"Reservation Warehouse\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        long warehouseId = numericId(warehouse);

        MvcResult product = mockMvc.perform(post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"RT-SKU-" + suffix + "\",\"name\":\"Reservation Product\","
                                + "\"categoryId\":" + categoryId + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        long productId = numericId(product);

        ResourceIds ids = new ResourceIds(warehouseId, productId);
        mockMvc.perform(put(stockUrl(ids))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":5}"))
                .andExpect(status().isOk());
        return ids;
    }

    private void assertAvailable(ResourceIds ids, int expected) throws Exception {
        mockMvc.perform(get(stockUrl(ids)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(expected));
    }

    private long numericId(MvcResult result) throws Exception {
        JsonNode id = objectMapper.readTree(result.getResponse().getContentAsString()).get("id");
        assertTrue(id != null && id.isIntegralNumber(), "response id must be numeric");
        long value = id.longValue();
        assertTrue(value > 0, "response id must be positive");
        return value;
    }

    private String orderJson(ResourceIds ids, int quantity) {
        return "{\"warehouseId\":" + ids.warehouseId + ",\"items\":[{\"productId\":"
                + ids.productId + ",\"quantity\":" + quantity + "}]}";
    }

    private String stockUrl(ResourceIds ids) {
        return "/api/v1/warehouses/" + ids.warehouseId + "/stocks/" + ids.productId;
    }

    private record ResourceIds(long warehouseId, long productId) {
    }
}
