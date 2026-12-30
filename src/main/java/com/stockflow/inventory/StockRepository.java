package com.stockflow.inventory;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StockRepository extends JpaRepository<Stock, Long> {

    // Rows come back ordered by product ID so every writer acquires locks in the same order.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.warehouseId = :warehouseId and s.productId in :productIds "
            + "order by s.productId")
    List<Stock> findAllForUpdate(@Param("warehouseId") long warehouseId,
                                 @Param("productIds") Collection<Long> productIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Stock s where s.warehouseId = :warehouseId and s.productId = :productId")
    Optional<Stock> findForUpdate(@Param("warehouseId") long warehouseId,
                                  @Param("productId") long productId);

    @Query("select s from Stock s where s.warehouseId = :warehouseId and s.productId = :productId")
    Optional<Stock> findStock(@Param("warehouseId") long warehouseId,
                              @Param("productId") long productId);
}
