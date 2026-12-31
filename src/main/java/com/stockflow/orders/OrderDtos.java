package com.stockflow.orders;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record PlaceOrderRequest(
            @NotNull Long warehouseId,
            @NotEmpty @Size(max = 100) List<@NotNull @Valid OrderLineRequest> items) {
    }

    public record OrderLineRequest(
            @NotNull Long productId,
            @NotNull @Positive Integer quantity) {
    }

    public record OrderResponse(long id, long warehouseId, String status, List<OrderLineResponse> items) {
    }

    public record OrderLineResponse(long productId, int quantity) {
    }
}
