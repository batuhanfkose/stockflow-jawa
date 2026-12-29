package com.stockflow.product;

import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/products")
public class ProductController {
    private final ProductCatalog catalog;

    public ProductController(ProductCatalog catalog) {
        this.catalog = catalog;
    }

    @PostMapping
    public ResponseEntity<Product> create(@RequestBody CreateProductRequest request) {
        try {
            if (request == null) throw new IllegalArgumentException("Request body is required");
            Product product = catalog.create(request.sku(), request.name());
            return ResponseEntity.created(URI.create("/api/products/" + product.sku())).body(product);
        } catch (ProductCatalog.DuplicateSkuException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @GetMapping("/{sku}")
    public Product find(@PathVariable("sku") String sku) {
        try {
            if (sku == null || sku.isBlank()) throw new IllegalArgumentException("SKU is required");
            return catalog.find(sku)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @PutMapping("/{sku}")
    public Product rename(@PathVariable("sku") String sku, @RequestBody RenameProductRequest request) {
        try {
            if (sku == null || sku.isBlank()) throw new IllegalArgumentException("SKU is required");
            if (request == null) throw new IllegalArgumentException("Request body is required");
            return catalog.rename(sku, request.name())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Product not found"));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @GetMapping
    public List<Product> list(@RequestParam(name = "q", required = false) String query) {
        return catalog.search(query);
    }

    public record RenameProductRequest(String name) {}

    public record CreateProductRequest(String sku, String name) {}
}