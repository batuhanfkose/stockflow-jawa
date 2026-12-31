package com.stockflow.catalog;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.catalog.CatalogDtos.CategoryRequest;
import com.stockflow.catalog.CatalogDtos.CategoryResponse;
import com.stockflow.catalog.CatalogDtos.ProductRequest;
import com.stockflow.catalog.CatalogDtos.ProductResponse;
import com.stockflow.catalog.CatalogDtos.WarehouseRequest;
import com.stockflow.catalog.CatalogDtos.WarehouseResponse;
import com.stockflow.catalog.CatalogExceptions.ConflictException;
import com.stockflow.catalog.CatalogExceptions.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CatalogService {

    private final CategoryRepository categories;
    private final WarehouseRepository warehouses;
    private final ProductRepository products;
    private final AuditRecorder audit;

    public CatalogService(CategoryRepository categories,
                          WarehouseRepository warehouses,
                          ProductRepository products,
                          AuditRecorder audit) {
        this.categories = categories;
        this.warehouses = warehouses;
        this.products = products;
        this.audit = audit;
    }

    public CategoryResponse createCategory(CategoryRequest request) {
        Category saved = categories.save(new Category(request.name()));
        audit.record(AuditEventType.CATEGORY_CREATED, AuditResourceType.CATEGORY, String.valueOf(saved.getId()));
        return new CategoryResponse(saved.getId(), saved.getName());
    }

    public WarehouseResponse createWarehouse(WarehouseRequest request) {
        if (warehouses.existsByCode(request.code())) {
            throw new ConflictException("warehouse code already exists: " + request.code());
        }
        Warehouse saved = warehouses.save(new Warehouse(request.code(), request.name()));
        audit.record(AuditEventType.WAREHOUSE_CREATED, AuditResourceType.WAREHOUSE, String.valueOf(saved.getId()));
        return new WarehouseResponse(saved.getId(), saved.getCode(), saved.getName());
    }

    public ProductResponse createProduct(ProductRequest request) {
        Category category = categories.findById(request.categoryId())
                .orElseThrow(() -> new NotFoundException("category not found: " + request.categoryId()));
        if (products.existsBySku(request.sku())) {
            throw new ConflictException("product sku already exists: " + request.sku());
        }
        Product saved = products.save(new Product(request.sku(), request.name(), category));
        audit.record(AuditEventType.PRODUCT_CREATED, AuditResourceType.PRODUCT, String.valueOf(saved.getId()));
        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public ProductResponse getProduct(long id) {
        return products.findById(id)
                .map(CatalogService::toResponse)
                .orElseThrow(() -> new NotFoundException("product not found: " + id));
    }

    private static ProductResponse toResponse(Product product) {
        return new ProductResponse(
                product.getId(),
                product.getSku(),
                product.getName(),
                product.getCategory().getId());
    }
}
