package com.stockflow;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
@SpringBootTest
// Pinned so an exported SPRING_DATASOURCE_URL can never make the test migrate a real database.
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:context-load;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
class StockFlowApplicationTest {
    @Test void contextLoads() {}
}
