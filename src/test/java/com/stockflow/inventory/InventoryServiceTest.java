package com.stockflow.inventory;

import java.util.Optional;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.catalog.ProductRepository;
import com.stockflow.catalog.WarehouseRepository;
import com.stockflow.inventory.InventoryExceptions.ConflictException;
import com.stockflow.inventory.InventoryExceptions.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
class InventoryServiceTest {

    @Mock
    private StockRepository stocks;
    @Mock
    private WarehouseRepository warehouses;
    @Mock
    private ProductRepository products;
    @Mock
    private AuditRecorder audit;
    @InjectMocks
    private InventoryService inventory;

    @Test
    void unknownWarehouseIsNotFound() {
        assertThatThrownBy(() -> inventory.setQuantity(1, 2, 5))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("warehouse not found: 1");
        verifyNoInteractions(stocks, audit);
    }

    @Test
    void unknownProductIsNotFound() {
        when(warehouses.existsById(1L)).thenReturn(true);

        assertThatThrownBy(() -> inventory.setQuantity(1, 2, 5))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("product not found: 2");
        verifyNoInteractions(stocks, audit);
    }

    @Test
    void createsMissingStockRowAndAuditsIt() {
        when(warehouses.existsById(1L)).thenReturn(true);
        when(products.existsById(2L)).thenReturn(true);
        when(stocks.findForUpdate(1, 2)).thenReturn(Optional.empty());
        when(stocks.save(any(Stock.class))).thenAnswer(invocation -> {
            Stock saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 7L);
            return saved;
        });

        inventory.setQuantity(1, 2, 5);

        ArgumentCaptor<Stock> saved = ArgumentCaptor.forClass(Stock.class);
        verify(stocks).save(saved.capture());
        assertThat(saved.getValue().available()).isEqualTo(5);
        verify(audit).record(AuditEventType.STOCK_CHANGED, AuditResourceType.STOCK, "1:2");
    }

    @Test
    void quantityBelowReservedIsNeitherSavedNorAudited() {
        Stock stock = new Stock(1, 2);
        stock.setOnHand(5);
        stock.reserve(3);
        when(warehouses.existsById(1L)).thenReturn(true);
        when(products.existsById(2L)).thenReturn(true);
        when(stocks.findForUpdate(1, 2)).thenReturn(Optional.of(stock));

        assertThatThrownBy(() -> inventory.setQuantity(1, 2, 2)).isInstanceOf(ConflictException.class);

        verify(stocks, never()).save(any(Stock.class));
        verifyNoInteractions(audit);
    }

    @Test
    void availabilityOfMissingStockIsNotFound() {
        when(stocks.findStock(1, 2)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> inventory.getAvailable(1, 2)).isInstanceOf(NotFoundException.class);
    }
}
