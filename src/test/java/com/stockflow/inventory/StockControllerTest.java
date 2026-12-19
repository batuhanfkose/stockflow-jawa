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
class StockControllerTest {
    @Autowired MockMvc mvc;
    @Autowired ProductCatalog catalog;
    private String url;

    @BeforeEach void createProduct() {
        String sku = "ST-" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        catalog.create(sku, "Test stock");
        url = "/api/products/" + sku + "/stock";
    }

    @Test void receiptsIssuesAndHistoryAreExposed() throws Exception {
        mvc.perform(get(url)).andExpect(status().isOk()).andExpect(jsonPath("$.quantity").value(0));
        mvc.perform(post(url + "/receipts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":10}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(10));
        mvc.perform(post(url + "/issues").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":4}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.quantity").value(6));
        mvc.perform(get(url + "/movements")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].kind").value("ISSUE"))
                .andExpect(jsonPath("$[0].balanceAfter").value(6))
                .andExpect(jsonPath("$[1].kind").value("RECEIPT"));
    }

    @Test void rejectsInsufficientStockAndInvalidQuantities() throws Exception {
        mvc.perform(post(url + "/issues").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":1}")).andExpect(status().isConflict());
        mvc.perform(post(url + "/receipts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"quantity\":-1}")).andExpect(status().isBadRequest());
        mvc.perform(post(url + "/receipts").contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isBadRequest());
        mvc.perform(get(url + "/movements")).andExpect(jsonPath("$.length()").value(0));
    }

    @Test void unknownProductReturnsNotFound() throws Exception {
        mvc.perform(get("/api/products/MISSING-STOCK/stock")).andExpect(status().isNotFound());
    }
    @Test void rejectsFractionalAndOutOfRangeQuantities() throws Exception {
        for (String body : java.util.List.of("{\"quantity\":1.5}", "{\"quantity\":9223372036854775808}")) {
            mvc.perform(post(url + "/receipts").contentType(MediaType.APPLICATION_JSON)
                    .content(body)).andExpect(status().isBadRequest());
        }
        mvc.perform(get(url)).andExpect(jsonPath("$.quantity").value(0));
    }
}
