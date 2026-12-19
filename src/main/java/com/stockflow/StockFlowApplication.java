package com.stockflow;

import com.stockflow.product.ProductCatalog;
import com.stockflow.inventory.StockLedger;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class StockFlowApplication {
    public static void main(String[] args) {
        SpringApplication.run(StockFlowApplication.class, args);
    }

    @Bean
    ProductCatalog productCatalog() {
        return new ProductCatalog();
    }
    @Bean
    StockLedger stockLedger(ProductCatalog catalog) {
        return new StockLedger(catalog);
    }
}
