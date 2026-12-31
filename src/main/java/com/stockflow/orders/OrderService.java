package com.stockflow.orders;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.inventory.InventoryExceptions.BadRequestException;
import com.stockflow.inventory.InventoryExceptions.NotFoundException;
import com.stockflow.inventory.Stock;
import com.stockflow.inventory.StockRepository;
import com.stockflow.orders.OrderDtos.OrderLineRequest;
import com.stockflow.orders.OrderDtos.OrderLineResponse;
import com.stockflow.orders.OrderDtos.OrderResponse;
import com.stockflow.orders.OrderDtos.PlaceOrderRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional
public class OrderService {

    private final OrderRepository orders;
    private final StockRepository stocks;
    private final AuditRecorder audit;

    public OrderService(OrderRepository orders, StockRepository stocks, AuditRecorder audit) {
        this.orders = orders;
        this.stocks = stocks;
        this.audit = audit;
    }

    // Any thrown exception rolls back the order and every reservation made so far.
    public OrderResponse placeOrder(PlaceOrderRequest request) {
        Map<Long, Integer> quantities = new HashMap<>();
        for (OrderLineRequest line : request.items()) {
            if (quantities.putIfAbsent(line.productId(), line.quantity()) != null) {
                throw new BadRequestException("duplicate product in order: " + line.productId());
            }
        }

        List<Long> productIds = quantities.keySet().stream().sorted().toList();
        Map<Long, Stock> byProduct = lockStocks(request.warehouseId(), productIds);

        SalesOrder order = new SalesOrder(request.warehouseId());
        for (Long productId : productIds) {
            int quantity = quantities.get(productId);
            byProduct.get(productId).reserve(quantity);
            order.addItem(productId, quantity);
        }
        SalesOrder saved = orders.save(order);
        audit.record(AuditEventType.ORDER_CREATED, AuditResourceType.ORDER, String.valueOf(saved.getId()));
        return toResponse(saved);
    }

    // Locks the order first, then its stock rows. Repeated cancels are no-ops, so stock is restored once.
    public OrderResponse cancelOrder(long orderId) {
        SalesOrder order = orders.findForUpdate(orderId)
                .orElseThrow(() -> new NotFoundException("order not found: " + orderId));
        if (order.isCancelled()) {
            return toResponse(order);
        }

        List<Long> productIds = order.getItems().stream()
                .map(item -> item.getProductId())
                .sorted()
                .toList();
        Map<Long, Stock> byProduct = lockStocks(order.getWarehouseId(), productIds);
        for (OrderItem item : order.getItems()) {
            byProduct.get(item.getProductId()).release(item.getQuantity());
        }
        order.cancel();
        audit.record(AuditEventType.ORDER_CANCELLED, AuditResourceType.ORDER, String.valueOf(order.getId()));
        return toResponse(order);
    }

    // productIds must be sorted: the repository returns rows in that order, so locks are taken in ID order.
    private Map<Long, Stock> lockStocks(long warehouseId, List<Long> productIds) {
        List<Stock> locked = stocks.findAllForUpdate(warehouseId, productIds);
        Map<Long, Stock> byProduct = locked.stream()
                .collect(Collectors.toMap(Stock::getProductId, Function.identity()));
        for (Long productId : productIds) {
            if (!byProduct.containsKey(productId)) {
                throw new NotFoundException("stock not found for product " + productId
                        + " in warehouse " + warehouseId);
            }
        }
        return byProduct;
    }

    private static OrderResponse toResponse(SalesOrder order) {
        List<OrderLineResponse> lines = order.getItems().stream()
                .map(item -> new OrderLineResponse(item.getProductId(), item.getQuantity()))
                .toList();
        return new OrderResponse(order.getId(), order.getWarehouseId(), order.getStatus().name(), lines);
    }
}
