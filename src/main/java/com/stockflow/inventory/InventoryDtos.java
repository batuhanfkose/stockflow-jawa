package com.stockflow.inventory;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public final class InventoryDtos {

    private InventoryDtos() {
    }

    public record StockQuantityRequest(@NotNull @PositiveOrZero Integer quantity,
                                       @PositiveOrZero Integer expectedOnHand) {
    }

    public record AvailabilityResponse(int available) {
    }
}
