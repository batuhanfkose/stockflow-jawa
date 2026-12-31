package com.stockflow.panel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

import com.stockflow.catalog.CatalogDtos.CategoryResponse;
import com.stockflow.catalog.CatalogDtos.ProductResponse;
import com.stockflow.catalog.CatalogDtos.WarehouseResponse;
import com.stockflow.catalog.CategoryRepository;
import com.stockflow.catalog.Product;
import com.stockflow.catalog.ProductRepository;
import com.stockflow.catalog.WarehouseRepository;
import com.stockflow.orders.OrderDtos.OrderLineResponse;
import com.stockflow.orders.OrderDtos.OrderResponse;
import com.stockflow.orders.OrderRepository;
import com.stockflow.orders.SalesOrder;
import com.stockflow.panel.PanelDtos.AuditEventResponse;
import com.stockflow.panel.PanelDtos.PageResponse;
import com.stockflow.panel.PanelDtos.StockRowResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Read-only, paginated queries for the admin panel. */
@Service
@Transactional(readOnly = true)
public class PanelReadService {

    private final CategoryRepository categories;
    private final ProductRepository products;
    private final WarehouseRepository warehouses;
    private final OrderRepository orders;
    private final JdbcTemplate jdbc;

    public PanelReadService(CategoryRepository categories,
                            ProductRepository products,
                            WarehouseRepository warehouses,
                            OrderRepository orders,
                            JdbcTemplate jdbc) {
        this.categories = categories;
        this.products = products;
        this.warehouses = warehouses;
        this.orders = orders;
        this.jdbc = jdbc;
    }

    public PageResponse<CategoryResponse> categories(PageRequest page) {
        return toPage(categories.findAll(page.withSort(Sort.by("id"))),
                category -> new CategoryResponse(category.getId(), category.getName()));
    }

    public PageResponse<ProductResponse> products(String query, PageRequest page) {
        PageRequest sorted = page.withSort(Sort.by("id"));
        Page<Product> found = query == null || query.isEmpty()
                ? products.findAll(sorted)
                : products.search("%" + escapeLike(query) + "%", sorted);
        return toPage(found,
                product -> new ProductResponse(product.getId(), product.getSku(), product.getName(),
                        product.getCategory().getId()));
    }

    public PageResponse<WarehouseResponse> warehouses(PageRequest page) {
        return toPage(warehouses.findAll(page.withSort(Sort.by("id"))),
                warehouse -> new WarehouseResponse(warehouse.getId(), warehouse.getCode(), warehouse.getName()));
    }

    public PageResponse<StockRowResponse> stocks(long warehouseId, Long productId, PageRequest page) {
        if (!warehouses.existsById(warehouseId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "warehouse not found: " + warehouseId);
        }
        String where = "WHERE s.warehouse_id = ?";
        List<Object> args = new ArrayList<>(List.of(warehouseId));
        if (productId != null) {
            where += " AND s.product_id = ?";
            args.add(productId);
        }
        long total = count("SELECT COUNT(*) FROM stocks s " + where, args.toArray());
        args.add(page.getPageSize());
        args.add(page.getOffset());
        List<StockRowResponse> rows = jdbc.query(
                "SELECT s.product_id, p.sku, p.name, s.on_hand_quantity, s.reserved_quantity "
                        + "FROM stocks s JOIN products p ON p.id = s.product_id "
                        + where + " ORDER BY s.product_id LIMIT ? OFFSET ?",
                (rs, rowNumber) -> {
                    int onHand = rs.getInt("on_hand_quantity");
                    int reserved = rs.getInt("reserved_quantity");
                    return new StockRowResponse(rs.getLong("product_id"), rs.getString("sku"),
                            rs.getString("name"), onHand, reserved, onHand - reserved);
                },
                args.toArray());
        return page(rows, page, total);
    }

    // Order IDs are assigned in creation order, so descending ID is newest first.
    public PageResponse<OrderResponse> orders(PageRequest page) {
        return toPage(orders.findAll(page.withSort(Sort.by(Sort.Direction.DESC, "id"))),
                PanelReadService::toResponse);
    }

    public PageResponse<AuditEventResponse> auditEvents(PageRequest page) {
        long total = count("SELECT COUNT(*) FROM audit_events");
        List<AuditEventResponse> rows = jdbc.query(
                "SELECT id, event_type, actor, resource_type, resource_id, occurred_at "
                        + "FROM audit_events ORDER BY id DESC LIMIT ? OFFSET ?",
                (rs, rowNumber) -> new AuditEventResponse(rs.getLong("id"), rs.getString("event_type"),
                        rs.getString("actor"), rs.getString("resource_type"), rs.getString("resource_id"),
                        rs.getTimestamp("occurred_at").toInstant()),
                page.getPageSize(), page.getOffset());
        return page(rows, page, total);
    }

    private static String escapeLike(String text) {
        return text.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private long count(String sql, Object... args) {
        Long total = jdbc.queryForObject(sql, Long.class, args);
        return total == null ? 0 : total;
    }

    private static OrderResponse toResponse(SalesOrder order) {
        List<OrderLineResponse> lines = order.getItems().stream()
                .map(item -> new OrderLineResponse(item.getProductId(), item.getQuantity()))
                .sorted(Comparator.comparingLong(OrderLineResponse::productId))
                .toList();
        return new OrderResponse(order.getId(), order.getWarehouseId(), order.getStatus().name(), lines);
    }

    private static <E, T> PageResponse<T> toPage(Page<E> source, Function<E, T> mapper) {
        return new PageResponse<>(source.getContent().stream().map(mapper).toList(),
                source.getNumber(), source.getSize(), source.getTotalElements(), source.getTotalPages());
    }

    private static <T> PageResponse<T> page(List<T> rows, PageRequest page, long total) {
        long size = page.getPageSize();
        return new PageResponse<>(rows, page.getPageNumber(), page.getPageSize(), total, (total + size - 1) / size);
    }
}
