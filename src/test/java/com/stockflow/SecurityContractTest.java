package com.stockflow;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:security-contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password",
        "stockflow.security.warehouse-password=test-warehouse-password",
        "stockflow.security.sales-password=test-sales-password"
})
class SecurityContractTest {
    private static final long TEST_WAREHOUSE_ID = 1L;
    private static final long TEST_PRODUCT_ID = 1L;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void unauthenticatedProductRequestReturnsBasicChallenge() throws Exception {
        mockMvc.perform(get("/api/v1/products/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("Basic")));
    }

    @Test
    void salesCannotCreateCategory() throws Exception {
        mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales", "test-sales-password"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Security Contract Category\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminCanCreateCategory() throws Exception {
        mockMvc.perform(post("/api/v1/categories")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin", "test-admin-password"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Security Contract Category\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void warehouseCanAttemptStockAdjustmentAndSalesCanAttemptOrder() throws Exception {
        mockMvc.perform(put("/api/v1/warehouses/{warehouseId}/stocks/{productId}",
                                TEST_WAREHOUSE_ID, TEST_PRODUCT_ID)
                        .header(HttpHeaders.AUTHORIZATION, basic("warehouse", "test-warehouse-password"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantity\":-1}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/orders")
                        .header(HttpHeaders.AUTHORIZATION, basic("sales", "test-sales-password"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"warehouseId\":1,\"items\":[{\"productId\":1,\"quantity\":0}]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void wrongPasswordReturnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/products/1")
                        .header(HttpHeaders.AUTHORIZATION, basic("admin", "wrong-password")))
                .andExpect(status().isUnauthorized());
    }

    private String basic(String username, String password) {
        String credentials = username + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }
}
