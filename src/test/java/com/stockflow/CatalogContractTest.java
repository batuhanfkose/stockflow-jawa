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

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:catalog;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.flyway.enabled=true",
        "stockflow.security.admin-password=test-admin-password"
})
class CatalogContractTest {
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
    void createsCategoriesAndWarehouses() throws Exception {
        mockMvc.perform(post("/api/v1/categories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Contract Category Basics\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber());

        mockMvc.perform(post("/api/v1/warehouses")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CT-WH-BASICS\",\"name\":\"Contract Warehouse Basics\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber());
    }

    @Test
    void createsAndRetrievesProduct() throws Exception {
        long categoryId = createCategory("Contract Category Product");
        MvcResult productResult = mockMvc.perform(post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productJson("CT-SKU-PRODUCT", "Contract Product", categoryId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
        long productId = numericId(productResult);

        mockMvc.perform(get("/api/v1/products/{id}", productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(productId));
    }

    @Test
    void rejectsMalformedInput() throws Exception {
        mockMvc.perform(post("/api/v1/categories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsDuplicateSku() throws Exception {
        long categoryId = createCategory("Contract Category Duplicate");
        String sku = "CT-SKU-DUPLICATE";

        mockMvc.perform(post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productJson(sku, "Contract Product Original", categoryId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber());

        mockMvc.perform(post("/api/v1/products")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(productJson(sku, "Contract Product Duplicate", categoryId)))
                .andExpect(status().isConflict());
    }

    private long createCategory(String name) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/categories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"" + name + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andReturn();
        return numericId(result);
    }

    private long numericId(MvcResult result) throws Exception {
        JsonNode id = objectMapper.readTree(result.getResponse().getContentAsString()).get("id");
        assertTrue(id != null && id.isIntegralNumber(), "response id must be numeric");
        long value = id.longValue();
        assertTrue(value > 0, "response id must be positive");
        return value;
    }

    private String productJson(String sku, String name, long categoryId) {
        return "{\"sku\":\"" + sku + "\",\"name\":\"" + name + "\",\"categoryId\":" + categoryId + "}";
    }
}
