package com.stockflow.orders;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.hibernate.annotations.BatchSize;

import java.util.ArrayList;
import java.util.List;

// Named SalesOrder because "Order" is a reserved word in JPQL.
@Entity
@Table(name = "orders")
public class SalesOrder {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "warehouse_id", nullable = false)
    private long warehouseId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 16)
    private OrderStatus status;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "order_id", nullable = false)
    @BatchSize(size = 100) // One item query per page of orders, not one per order.
    private List<OrderItem> items = new ArrayList<>();

    protected SalesOrder() {
    }

    public SalesOrder(long warehouseId) {
        this.warehouseId = warehouseId;
        this.status = OrderStatus.RESERVED;
    }

    public void addItem(long productId, int quantity) {
        items.add(new OrderItem(productId, quantity));
    }

    public void cancel() {
        this.status = OrderStatus.CANCELLED;
    }

    public boolean isCancelled() {
        return status == OrderStatus.CANCELLED;
    }

    public Long getId() {
        return id;
    }

    public long getWarehouseId() {
        return warehouseId;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public List<OrderItem> getItems() {
        return items;
    }
}
