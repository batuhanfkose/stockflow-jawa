package com.stockflow.inventory;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.catalog.ProductRepository;
import com.stockflow.catalog.WarehouseRepository;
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
        if (!warehouses.existsById(warehouseId)) {
            throw new NotFoundException("warehouse not found: " + warehouseId);
        }
        if (!products.existsById(productId)) {
            throw new NotFoundException("product not found: " + productId);
        }
        Stock stock = stocks.findForUpdate(warehouseId, productId)
                .orElseGet(() -> new Stock(warehouseId, productId));
        stock.setOnHand(quantity);
        stocks.save(stock);
        audit.record(AuditEventType.STOCK_CHANGED, AuditResourceType.STOCK, warehouseId + ":" + productId);
    }

    @Transactional(readOnly = true)
    public int getAvailable(long warehouseId, long productId) {
        return stocks.findStock(warehouseId, productId)
                .map(Stock::available)
                .orElseThrow(() -> new NotFoundException(
                        "stock not found for product " + productId + " in warehouse " + warehouseId));
    }
}
