package com.stockflow.inventory;

import com.stockflow.audit.AuditRecorder;
import com.stockflow.catalog.ProductRepository;
import com.stockflow.catalog.WarehouseRepository;
import com.stockflow.inventory.InventoryExceptions.ConflictException;
import com.stockflow.inventory.InventoryExceptions.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class InventoryService {

    private final StockRepository stocks;
    private final WarehouseRepository warehouses;
    private final ProductRepository products;
    private final AuditRecorder audit;

    public InventoryService(StockRepository stocks,
                            WarehouseRepository warehouses,
                            ProductRepository products,
                            AuditRecorder audit) {
        this.stocks = stocks;
        this.warehouses = warehouses;
        this.products = products;
        this.audit = audit;
    }

    public void setQuantity(long warehouseId, long productId, int quantity) {
        setQuantity(warehouseId, productId, quantity, null);
    }

    // A non-null expectedOnHand must match the locked row (0 if there is none), otherwise nothing is written.
    public void setQuantity(long warehouseId, long productId, int quantity, Integer expectedOnHand) {
        if (!warehouses.existsById(warehouseId)) {
            throw new NotFoundException("warehouse not found: " + warehouseId);
        }
        if (!products.existsById(productId)) {
            throw new NotFoundException("product not found: " + productId);
        }
        Stock stock = stocks.findForUpdate(warehouseId, productId)
                .orElseGet(() -> new Stock(warehouseId, productId));
        int previous = stock.onHand();
        if (expectedOnHand != null && expectedOnHand != previous) {
            throw new ConflictException("stock changed: on-hand quantity is " + previous
                    + ", expected " + expectedOnHand);
        }
        stock.setOnHand(quantity);
        stocks.save(stock);
        audit.recordStockChange(warehouseId + ":" + productId, previous, quantity);
    }

    @Transactional(readOnly = true)
    public int getAvailable(long warehouseId, long productId) {
        return stocks.findStock(warehouseId, productId)
                .map(Stock::available)
                .orElseThrow(() -> new NotFoundException(
                        "stock not found for product " + productId + " in warehouse " + warehouseId));
    }
}
