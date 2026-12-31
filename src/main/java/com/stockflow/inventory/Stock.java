package com.stockflow.inventory;

import com.stockflow.inventory.InventoryExceptions.ConflictException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "stocks")
public class Stock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "warehouse_id", nullable = false)
    private long warehouseId;

    @Column(name = "product_id", nullable = false)
    private long productId;

    @Column(name = "on_hand_quantity", nullable = false)
    private int onHand;

    @Column(name = "reserved_quantity", nullable = false)
    private int reserved;

    protected Stock() {
    }

    public Stock(long warehouseId, long productId) {
        this.warehouseId = warehouseId;
        this.productId = productId;
    }

    public long getWarehouseId() {
        return warehouseId;
    }

    public long getProductId() {
        return productId;
    }

    public int onHand() {
        return onHand;
    }

    // Invariant 0 <= reserved <= onHand <= Integer.MAX_VALUE keeps this subtraction overflow-free.
    public int available() {
        return onHand - reserved;
    }

    public void setOnHand(int quantity) {
        if (quantity < reserved) {
            throw new ConflictException("on-hand quantity " + quantity
                    + " is below reserved quantity " + reserved);
        }
        this.onHand = quantity;
    }

    public void reserve(int quantity) {
        if (quantity > available()) {
            throw new ConflictException("insufficient stock for product " + productId
                    + ": available " + available() + ", requested " + quantity);
        }
        // quantity <= available() means reserved + quantity <= onHand, so this cannot overflow.
        this.reserved += quantity;
    }

    public void release(int quantity) {
        if (quantity > reserved) {
            throw new IllegalStateException("cannot release " + quantity
                    + " of product " + productId + ": only " + reserved + " reserved");
        }
        this.reserved -= quantity;
    }
}
