package com.stockflow.orders;

import java.util.List;
import java.util.Optional;

import com.stockflow.audit.AuditEventType;
import com.stockflow.audit.AuditRecorder;
import com.stockflow.audit.AuditResourceType;
import com.stockflow.inventory.InventoryExceptions.BadRequestException;
import com.stockflow.inventory.InventoryExceptions.NotFoundException;
import com.stockflow.inventory.Stock;
import com.stockflow.inventory.StockRepository;
import com.stockflow.orders.OrderDtos.OrderLineRequest;
import com.stockflow.orders.OrderDtos.OrderResponse;
import com.stockflow.orders.OrderDtos.PlaceOrderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orders;
    @Mock
    private StockRepository stocks;
    @Mock
    private AuditRecorder audit;
    @InjectMocks
    private OrderService service;

    @Test
    void duplicateLineIsRejectedBeforeAnyLock() {
        PlaceOrderRequest request = new PlaceOrderRequest(1L,
                List.of(new OrderLineRequest(5L, 1), new OrderLineRequest(5L, 2)));

        assertThatThrownBy(() -> service.placeOrder(request))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("duplicate product in order: 5");
        verifyNoInteractions(orders, stocks, audit);
    }

    @Test
    void missingStockRejectsTheOrder() {
        when(stocks.findAllForUpdate(1L, List.of(5L))).thenReturn(List.of());

        PlaceOrderRequest request = new PlaceOrderRequest(1L, List.of(new OrderLineRequest(5L, 1)));

        assertThatThrownBy(() -> service.placeOrder(request))
                .isInstanceOf(NotFoundException.class)
                .hasMessage("stock not found for product 5 in warehouse 1");
        verifyNoInteractions(orders, audit);
    }

    @Test
    void locksStockInAscendingProductOrder() {
        List<Long> sorted = List.of(2L, 5L, 9L);
        when(stocks.findAllForUpdate(1L, sorted))
                .thenReturn(List.of(stockOf(2, 10), stockOf(5, 10), stockOf(9, 10)));
        when(orders.save(any(SalesOrder.class))).thenAnswer(invocation -> withId(invocation.getArgument(0), 42L));

        OrderResponse response = service.placeOrder(new PlaceOrderRequest(1L, List.of(
                new OrderLineRequest(9L, 1), new OrderLineRequest(2L, 1), new OrderLineRequest(5L, 1))));

        verify(stocks).findAllForUpdate(1L, sorted);
        assertThat(response.id()).isEqualTo(42L);
        assertThat(response.items()).extracting(line -> line.productId()).containsExactlyElementsOf(sorted);
        verify(audit).record(AuditEventType.ORDER_CREATED, AuditResourceType.ORDER, "42");
    }

    @Test
    void repeatedCancelReleasesStockOnce() {
        SalesOrder order = withId(new SalesOrder(1L), 42L);
        order.addItem(5L, 3);
        Stock stock = stockOf(5, 10);
        stock.reserve(7); // 3 for this order, 4 for another one
        when(orders.findForUpdate(42L)).thenReturn(Optional.of(order));
        when(stocks.findAllForUpdate(1L, List.of(5L))).thenReturn(List.of(stock));

        assertThat(service.cancelOrder(42L).status()).isEqualTo("CANCELLED");
        assertThat(service.cancelOrder(42L).status()).isEqualTo("CANCELLED");

        assertThat(stock.available()).isEqualTo(6);
        verify(orders, times(2)).findForUpdate(42L);
        verify(stocks, times(1)).findAllForUpdate(1L, List.of(5L));
        verify(audit, times(1)).record(AuditEventType.ORDER_CANCELLED, AuditResourceType.ORDER, "42");
    }

    private static Stock stockOf(long productId, int onHand) {
        Stock stock = new Stock(1L, productId);
        stock.setOnHand(onHand);
        return stock;
    }

    private static SalesOrder withId(SalesOrder order, long id) {
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }
}
