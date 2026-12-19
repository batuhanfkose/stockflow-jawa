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
    @Test void renamePreservesSkuAndRejectsInvalidNames() {
        var catalog = new ProductCatalog();
        catalog.create("P-1", "Old");
        assertEquals(new Product("P-1", "New"), catalog.rename("p-1", " New ").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> catalog.rename("P-1", " "));
        assertEquals("New", catalog.find("P-1").orElseThrow().name());
        assertTrue(catalog.rename("UNKNOWN", "New").isEmpty());
    }
}
