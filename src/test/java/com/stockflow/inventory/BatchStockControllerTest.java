package com.stockflow.inventory;

import com.stockflow.product.ProductCatalog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class BatchStockControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ProductCatalog catalog;
    @Autowired StockLedger ledger;
    private String first, second;

    @BeforeEach void setup() {
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 16);
        first = "B1-" + suffix;
        second = "B2-" + suffix;
        catalog.create(first, "First");
        catalog.create(second, "Second");
        ledger.receive(first, 10);
        ledger.receive(second, 5);
    }

    private String payload(String sku2, String quantity) {
        return """
                {"lines":[{"sku":"%s","quantity":3},{"sku":"%s","quantity":%s}]}
                """.formatted(first, sku2, quantity);
    }

    @Test void batchIssuesBothProducts() throws Exception {
        mvc.perform(post("/api/stock/batch-issues").contentType(MediaType.APPLICATION_JSON)
                .content(payload(second, "2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['" + first.toUpperCase(java.util.Locale.ROOT) + "']").value(7))
                .andExpect(jsonPath("$['" + second.toUpperCase(java.util.Locale.ROOT) + "']").value(3));
    }

    @Test void batchReceivesBothProducts() throws Exception {
        mvc.perform(post("/api/stock/batch-receipts").contentType(MediaType.APPLICATION_JSON)
                .content(payload(second, "2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['" + first.toUpperCase(java.util.Locale.ROOT) + "']").value(13))
                .andExpect(jsonPath("$['" + second.toUpperCase(java.util.Locale.ROOT) + "']").value(7));
    }

    @Test void invalidOrInsufficientBatchKeepsOriginalBalances() throws Exception {
        mvc.perform(post("/api/stock/batch-issues").contentType(MediaType.APPLICATION_JSON)
                .content(payload(second, "6"))).andExpect(status().isConflict());
        mvc.perform(post("/api/stock/batch-issues").contentType(MediaType.APPLICATION_JSON)
                .content(payload(second, "1.5"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/stock/batch-issues").contentType(MediaType.APPLICATION_JSON)
                .content(payload("UNKNOWN", "1"))).andExpect(status().isNotFound());
        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
        org.junit.jupiter.api.Assertions.assertEquals(5, ledger.quantity(second));
    }

    @Test void malformedBatchLinesAreRejectedBeforeAnyMutation() throws Exception {
        for (String bad : java.util.List.of("{\"lines\":[null]}", "{\"lines\":[{\"sku\":\"" + first + "\"}]}")) {
            mvc.perform(post("/api/stock/batch-issues").contentType(MediaType.APPLICATION_JSON)
                    .content(bad)).andExpect(status().isBadRequest());
            mvc.perform(post("/api/stock/batch-receipts").contentType(MediaType.APPLICATION_JSON)
                    .content(bad)).andExpect(status().isBadRequest());
        }
        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
        org.junit.jupiter.api.Assertions.assertEquals(5, ledger.quantity(second));
        org.junit.jupiter.api.Assertions.assertEquals(1, ledger.history(first).size());
    }
}
