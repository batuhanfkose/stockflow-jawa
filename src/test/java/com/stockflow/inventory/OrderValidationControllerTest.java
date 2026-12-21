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
class OrderValidationControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ProductCatalog catalog;
    @Autowired StockLedger ledger;
    private String first;

    @BeforeEach void setup() {
        String suffix = java.util.UUID.randomUUID().toString().substring(0, 16);
        first = "ORD-" + suffix;
        catalog.create(first, "Order Item");
        ledger.receive(first, 10);
    }

    @Test void validatesOrderSuccessfullyWithoutChangingStock() throws Exception {
        String payload = "{\"lines\":[{\"sku\":\"" + first + "\",\"quantity\":5}]}";
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true));

        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
        org.junit.jupiter.api.Assertions.assertEquals(1, ledger.history(first).size());
    }

    @Test void rejectsInsufficientStockWithoutChangingStock() throws Exception {
        String payload = "{\"lines\":[{\"sku\":\"" + first + "\",\"quantity\":15}]}";
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON)
                .content(payload))
                .andExpect(status().isConflict());

        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
    }

    @Test void rejectsAggregateQuantityOverflow() throws Exception {
        String payload = "{\"lines\":[{\"sku\":\"" + first + "\",\"quantity\":9223372036854775807},{\"sku\":\"" + first + "\",\"quantity\":1}]}";
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isConflict());
        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
    }

    @Test void aggregatesDuplicateSkuLinesBeforeCheckingAvailability() throws Exception {
        String payload = "{\"lines\":[{\"sku\":\"" + first + "\",\"quantity\":6},{\"sku\":\"" + first + "\",\"quantity\":5}]}";
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isConflict());
        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
        org.junit.jupiter.api.Assertions.assertEquals(1, ledger.history(first).size());
    }

    @Test void rejectsUnknownProduct() throws Exception {
        String payload = "{\"lines\":[{\"sku\":\"MISSING-" + java.util.UUID.randomUUID().toString().substring(0, 16) + "\",\"quantity\":1}]}";
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isNotFound());
    }

    @Test void rejectsFractionalQuantityAndEmptyOrder() throws Exception {
        String payload = "{\"lines\":[{\"sku\":\"" + first + "\",\"quantity\":1.5}]}";
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON).content(payload))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/orders/validate").contentType(MediaType.APPLICATION_JSON).content("{\"lines\":[]}"))
                .andExpect(status().isBadRequest());
        org.junit.jupiter.api.Assertions.assertEquals(10, ledger.quantity(first));
    }
}
