package com.stockflow.product;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class ProductControllerTest {
    @Autowired
    MockMvc mvc;

    @Test
    void createsAndFindsProductByNormalizedSku() throws Exception {
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"watch-001\",\"name\":\"  Vintage Watch  \"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "/api/products/WATCH-001"))
                .andExpect(jsonPath("$.sku").value("WATCH-001"))
                .andExpect(jsonPath("$.name").value("Vintage Watch"));

        mvc.perform(get("/api/products/watch-001"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sku").value("WATCH-001"));
    }

    @Test
    void duplicateSkuIsRejectedWithoutOverwritingOriginal() throws Exception {
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"dup-001\",\"name\":\"Original\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"DUP-001\",\"name\":\"Replacement\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/products/DUP-001"))
                .andExpect(jsonPath("$.name").value("Original"));
    }

    @Test
    void rejectsInvalidSkuAndBlankName() throws Exception {
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"bad sku\",\"name\":\"Watch\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"VALID-001\",\"name\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void returnsNotFoundForUnknownSku() throws Exception {
        mvc.perform(get("/api/products/UNKNOWN-987"))
                .andExpect(status().isNotFound());
    }

    @Test
    void listsCreatedProducts() throws Exception {
        mvc.perform(post("/api/products").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"LIST-001\",\"name\":\"Test Product\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/products"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].sku", hasItem("LIST-001")));
    }
}
