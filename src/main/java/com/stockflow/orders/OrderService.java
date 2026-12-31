package com.stockflow.orders;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.inventory.InventoryExceptions.BadRequestException;
import com.stockflow.inventory.InventoryExceptions.ConflictException;
import com.stockflow.inventory.InventoryExceptions.NotFoundException;
import com.stockflow.inventory.Stock;
import com.stockflow.inventory.StockRepository;
import com.stockflow.orders.OrderDtos.OrderLineRequest;
import com.stockflow.orders.OrderDtos.OrderLineResponse;
import com.stockflow.orders.OrderDtos.OrderResponse;
import com.stockflow.orders.OrderDtos.PlaceOrderRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional
public class OrderService {

    private static final int MAX_KEY_LENGTH = 64;

    private final OrderRepository orders;
    private final StockRepository stocks;
    private final AuditRecorder audit;
    private final IdempotencyKeys idempotencyKeys;

    public OrderService(OrderRepository orders, StockRepository stocks, AuditRecorder audit,
                        IdempotencyKeys idempotencyKeys) {
        this.orders = orders;
        this.stocks = stocks;
        this.audit = audit;
        this.idempotencyKeys = idempotencyKeys;
    }

    public OrderResponse placeOrder(PlaceOrderRequest request) {
        return placeOrder(request, null, null);
    }

    // Any thrown exception rolls back the order, every reservation made so far and the key claim.
    public OrderResponse placeOrder(PlaceOrderRequest request, String actor, String key) {
        if (key != null && (key.isBlank() || key.length() > MAX_KEY_LENGTH)) {
            throw new BadRequestException("Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters");
        }
        Map<Long, Integer> quantities = new HashMap<>();
        for (OrderLineRequest line : request.items()) {
            if (quantities.putIfAbsent(line.productId(), line.quantity()) != null) {
                throw new BadRequestException("duplicate product in order: " + line.productId());
            }
        }

        List<Long> productIds = quantities.keySet().stream().sorted().toList();
        if (key != null) {
            String hash = requestHash(request.warehouseId(), productIds, quantities);
            if (!idempotencyKeys.claim(actor, key, hash)) {
                return existingOrder(actor, key, hash);
            }
        }
        Map<Long, Stock> byProduct = lockStocks(request.warehouseId(), productIds);

        SalesOrder order = new SalesOrder(request.warehouseId());
        for (Long productId : productIds) {
            int quantity = quantities.get(productId);
            byProduct.get(productId).reserve(quantity);
            order.addItem(productId, quantity);
        }
        SalesOrder saved = orders.save(order);
        if (key != null) {
            idempotencyKeys.complete(actor, key, saved.getId());
        }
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

    private OrderResponse existingOrder(String actor, String key, String hash) {
        IdempotencyKeys.Claim claim = idempotencyKeys.find(actor, key);
        if (!claim.requestHash().equals(hash)) {
            throw new ConflictException("Idempotency-Key was already used for a different order");
        }
        return orders.findById(claim.orderId())
                .map(OrderService::toResponse)
                .orElseThrow(() -> new IllegalStateException("order not found for idempotency key"));
    }

    // Line order does not change what is ordered, so lines are hashed in product ID order.
    private static String requestHash(long warehouseId, List<Long> productIds, Map<Long, Integer> quantities) {
        String content = warehouseId + ";" + productIds.stream()
                .map(id -> id + ":" + quantities.get(id))
                .collect(Collectors.joining(","));
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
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
                .sorted(Comparator.comparingLong(OrderLineResponse::productId))
                .toList();
        return new OrderResponse(order.getId(), order.getWarehouseId(), order.getStatus().name(), lines);
    }
}
