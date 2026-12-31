package com.stockflow.catalog;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long> {

    boolean existsBySku(String sku);

    // The caller escapes LIKE metacharacters in the pattern with '!'.
    @Query("select p from Product p where lower(p.sku) like lower(:pattern) escape '!' "
            + "or lower(p.name) like lower(:pattern) escape '!'")
    Page<Product> search(@Param("pattern") String pattern, Pageable pageable);
}
