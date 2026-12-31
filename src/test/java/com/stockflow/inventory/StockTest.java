package com.stockflow.inventory;

import com.stockflow.inventory.InventoryExceptions.ConflictException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StockTest {

    @Test
    void reserveAndReleaseMoveAvailableQuantity() {
        Stock stock = stockOf(10);

        stock.reserve(4);
        assertThat(stock.available()).isEqualTo(6);

        stock.release(4);
        assertThat(stock.available()).isEqualTo(10);
    }

    @Test
    void rejectsReservingMoreThanAvailableAndKeepsState() {
        Stock stock = stockOf(3);

        assertThatThrownBy(() -> stock.reserve(4))
                .isInstanceOf(ConflictException.class)
                .hasMessage("insufficient stock for product 2: available 3, requested 4");
        assertThat(stock.available()).isEqualTo(3);
    }

    @Test
    void rejectsReleasingMoreThanReserved() {
        Stock stock = stockOf(3);
        stock.reserve(1);

        assertThatThrownBy(() -> stock.release(2)).isInstanceOf(IllegalStateException.class);
        assertThat(stock.available()).isEqualTo(2);
    }

    @Test
    void onHandCannotDropBelowReserved() {
        Stock stock = stockOf(5);
        stock.reserve(3);

        assertThatThrownBy(() -> stock.setOnHand(2)).isInstanceOf(ConflictException.class);
        stock.setOnHand(3);
        assertThat(stock.available()).isZero();
    }

    @Test
    void reservationNearIntegerLimitDoesNotOverflow() {
        Stock stock = stockOf(Integer.MAX_VALUE);
        stock.reserve(Integer.MAX_VALUE);

        assertThatThrownBy(() -> stock.reserve(1)).isInstanceOf(ConflictException.class);
        assertThat(stock.available()).isZero();
    }

    private static Stock stockOf(int onHand) {
        Stock stock = new Stock(1, 2);
        stock.setOnHand(onHand);
        return stock;
    }
}
