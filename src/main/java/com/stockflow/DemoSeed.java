package com.stockflow;

import java.util.List;

import com.stockflow.catalog.CatalogDtos.CategoryRequest;
import com.stockflow.catalog.CatalogDtos.ProductRequest;
import com.stockflow.catalog.CatalogDtos.WarehouseRequest;
import com.stockflow.catalog.CatalogService;
import com.stockflow.catalog.WarehouseRepository;
import com.stockflow.inventory.InventoryService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sample data for local demonstrations, loaded only when the {@code demo} profile is active. It goes
 * through the application services, so it is audited under the actor {@code demo-seed}; that name is
 * not a login account. All rows commit together, and an existing demo warehouse skips the seed.
 */
@Component
@Profile("demo")
class DemoSeed implements ApplicationRunner {

    private static final String WAREHOUSE_CODE = "DEMO-WH";

    private final CatalogService catalog;
    private final InventoryService inventory;
    private final WarehouseRepository warehouses;
    private final TransactionTemplate transaction;

    DemoSeed(CatalogService catalog, InventoryService inventory,
             WarehouseRepository warehouses, TransactionTemplate transaction) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.warehouses = warehouses;
        this.transaction = transaction;
    }

    @Override
    public void run(ApplicationArguments args) {
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated("demo-seed", null, List.of()));
        SecurityContextHolder.setContext(context);
        try {
            transaction.executeWithoutResult(status -> seed());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private void seed() {
        if (warehouses.existsByCode(WAREHOUSE_CODE)) {
            return;
        }
        long categoryId = catalog.createCategory(new CategoryRequest("Demo Category")).id();
        long warehouseId = catalog.createWarehouse(new WarehouseRequest(WAREHOUSE_CODE, "Demo Warehouse")).id();
        long productId = catalog.createProduct(new ProductRequest("DEMO-SKU-1", "Demo Product", categoryId)).id();
        inventory.setQuantity(warehouseId, productId, 100);
    }
}
