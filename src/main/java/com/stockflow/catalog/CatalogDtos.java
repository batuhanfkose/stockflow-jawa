package com.stockflow.catalog;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public final class CatalogDtos {

    private CatalogDtos() {
    }

    public record CategoryRequest(
            @NotBlank @Size(max = 120) String name) {
    }

    public record CategoryResponse(long id, String name) {
    }

    public record WarehouseRequest(
            @NotBlank @Size(max = 32) String code,
            @NotBlank @Size(max = 120) String name) {
    }

    public record WarehouseResponse(long id, String code, String name) {
    }

    public record ProductRequest(
            @NotBlank @Size(max = 64) String sku,
            @NotBlank @Size(max = 200) String name,
            @NotNull @Positive Long categoryId) {
    }

    public record ProductResponse(long id, String sku, String name, long categoryId) {
    }
}
