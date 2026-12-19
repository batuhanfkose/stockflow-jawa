package com.stockflow.product;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProductCatalogTest {
    @Test void searchMatchesNameAndSkuIgnoringCaseAndSorts() {
        var catalog = new ProductCatalog();
        catalog.create("W-2", "Vintage Watch");
        catalog.create("W-1", "Vintage Clock");
        catalog.create("OTHER", "Strap");
        assertEquals(java.util.List.of("W-1", "W-2"),
                catalog.search(" vintage ").stream().map(Product::sku).toList());
        assertEquals("W-2", catalog.search("w-2").getFirst().sku());
        assertEquals(3, catalog.search(" ").size());
        assertTrue(catalog.search("missing").isEmpty());
    }
}
