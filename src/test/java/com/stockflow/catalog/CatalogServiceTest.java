package com.stockflow.catalog;

import java.util.Optional;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.catalog.CatalogDtos.CategoryRequest;
import com.stockflow.catalog.CatalogDtos.CategoryResponse;
import com.stockflow.catalog.CatalogDtos.ProductRequest;
import com.stockflow.catalog.CatalogDtos.ProductResponse;
import com.stockflow.catalog.CatalogDtos.WarehouseRequest;
import com.stockflow.catalog.CatalogExceptions.ConflictException;
import com.stockflow.catalog.CatalogExceptions.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CatalogServiceTest {

    @Mock
    private CategoryRepository categories;
    @Mock
    private WarehouseRepository warehouses;
    @Mock
    private ProductRepository products;
    @Mock
    private AuditRecorder audit;
    @InjectMocks
    private CatalogService catalog;

    @Test
    void createsCategoryAndAuditsIt() {
        when(categories.save(any(Category.class))).thenAnswer(invocation -> withId(invocation.getArgument(0), 3L));

        assertThat(catalog.createCategory(new CategoryRequest("Tools")))
                .isEqualTo(new CategoryResponse(3L, "Tools"));
        verify(audit).record(AuditEventType.CATEGORY_CREATED, AuditResourceType.CATEGORY, "3");
    }

    @Test
    void duplicateWarehouseCodeIsAConflict() {
        when(warehouses.existsByCode("WH-1")).thenReturn(true);

        assertThatThrownBy(() -> catalog.createWarehouse(new WarehouseRequest("WH-1", "Main")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("warehouse code already exists: WH-1");
        verify(warehouses, never()).save(any(Warehouse.class));
        verifyNoInteractions(audit);
    }

    @Test
    void productWithUnknownCategoryIsNotFound() {
        when(categories.findById(9L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> catalog.createProduct(new ProductRequest("SKU-1", "Hammer", 9L)))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("category not found: 9");
        verifyNoInteractions(products, audit);
    }

    @Test
    void duplicateSkuIsAConflict() {
        when(categories.findById(3L)).thenReturn(Optional.of(withId(new Category("Tools"), 3L)));
        when(products.existsBySku("SKU-1")).thenReturn(true);

        assertThatThrownBy(() -> catalog.createProduct(new ProductRequest("SKU-1", "Hammer", 3L)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("product sku already exists: SKU-1");
        verify(products, never()).save(any(Product.class));
        verifyNoInteractions(audit);
    }

    @Test
    void createsProductAndAuditsIt() {
        when(categories.findById(3L)).thenReturn(Optional.of(withId(new Category("Tools"), 3L)));
        when(products.save(any(Product.class))).thenAnswer(invocation -> withId(invocation.getArgument(0), 4L));

        assertThat(catalog.createProduct(new ProductRequest("SKU-1", "Hammer", 3L)))
                .isEqualTo(new ProductResponse(4L, "SKU-1", "Hammer", 3L));
        verify(audit).record(AuditEventType.PRODUCT_CREATED, AuditResourceType.PRODUCT, "4");
    }

    @Test
    void unknownProductIsNotFound() {
        when(products.findById(8L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> catalog.getProduct(8L))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("product not found: 8");
    }

    private static <T> T withId(T entity, long id) {
        ReflectionTestUtils.setField(entity, "id", id);
        return entity;
    }
}
