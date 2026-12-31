package com.stockflow.panel;

import java.util.List;

import com.stockflow.catalog.CatalogDtos.CategoryResponse;
import com.stockflow.catalog.CatalogDtos.ProductResponse;
import com.stockflow.catalog.CatalogDtos.WarehouseResponse;
import com.stockflow.orders.OrderDtos.OrderResponse;
import com.stockflow.panel.PanelDtos.AuditEventResponse;
import com.stockflow.panel.PanelDtos.MeResponse;
import com.stockflow.panel.PanelDtos.PageResponse;
import com.stockflow.panel.PanelDtos.StockRowResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Read APIs for the admin panel. Role rules live in SecurityConfig. */
@RestController
@RequestMapping("/api/v1")
public class PanelController {

    static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_QUERY_LENGTH = 64;
    private static final String DEFAULT_PAGE_SIZE = "20";
    private static final String ROLE_PREFIX = "ROLE_";

    private final PanelReadService reads;

    public PanelController(PanelReadService reads) {
        this.reads = reads;
    }

    @GetMapping("/categories")
    public PageResponse<CategoryResponse> categories(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return reads.categories(pageRequest(page, size));
    }

    @GetMapping("/products")
    public PageResponse<ProductResponse> products(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size,
            @RequestParam(required = false) String q) {
        if (q != null && q.indexOf('\0') >= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "q must not contain a NUL character");
        }
        if (q != null && q.length() > MAX_QUERY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "q must be at most " + MAX_QUERY_LENGTH + " characters");
        }
        return reads.products(q, pageRequest(page, size));
    }

    @GetMapping("/warehouses")
    public PageResponse<WarehouseResponse> warehouses(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return reads.warehouses(pageRequest(page, size));
    }

    @GetMapping("/warehouses/{warehouseId}/stocks")
    public PageResponse<StockRowResponse> stocks(
            @PathVariable long warehouseId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size,
            @RequestParam(required = false) Long productId) {
        return reads.stocks(warehouseId, productId, pageRequest(page, size));
    }

    @GetMapping("/orders")
    public PageResponse<OrderResponse> orders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return reads.orders(pageRequest(page, size));
    }

    @GetMapping("/audit-events")
    public PageResponse<AuditEventResponse> auditEvents(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = DEFAULT_PAGE_SIZE) int size) {
        return reads.auditEvents(pageRequest(page, size));
    }

    @GetMapping("/me")
    public MeResponse me(Authentication authentication) {
        List<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith(ROLE_PREFIX))
                .map(authority -> authority.substring(ROLE_PREFIX.length()))
                .sorted()
                .toList();
        return new MeResponse(authentication.getName(), roles);
    }

    // The offset limit keeps page * size within what the database query layer accepts.
    private static PageRequest pageRequest(int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE || (long) page * size > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "page must be 0 or more and size between 1 and " + MAX_PAGE_SIZE);
        }
        return PageRequest.of(page, size);
    }
}
