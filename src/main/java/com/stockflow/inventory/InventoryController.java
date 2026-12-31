package com.stockflow.inventory;

import com.stockflow.inventory.InventoryDtos.AvailabilityResponse;
import com.stockflow.inventory.InventoryDtos.StockQuantityRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class InventoryController {

    private final InventoryService inventory;

    public InventoryController(InventoryService inventory) {
        this.inventory = inventory;
    }

    @PutMapping("/warehouses/{warehouseId}/stocks/{productId}")
    public ResponseEntity<Void> setQuantity(@PathVariable long warehouseId,
                                            @PathVariable long productId,
                                            @Valid @RequestBody StockQuantityRequest request) {
        inventory.setQuantity(warehouseId, productId, request.quantity(), request.expectedOnHand());
        return ResponseEntity.ok().build();
    }

    @GetMapping("/warehouses/{warehouseId}/stocks/{productId}")
    public AvailabilityResponse getAvailable(@PathVariable long warehouseId, @PathVariable long productId) {
        return new AvailabilityResponse(inventory.getAvailable(warehouseId, productId));
    }
}
