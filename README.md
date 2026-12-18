# StockFlow

AI-assisted Java portfolio project for inventory and order management. Automated contributions are explicitly identified and reviewed before merging.

## Current API (development prototype)

Run with Java 21: `mvn spring-boot:run`.

- `POST /api/products` — body: `{"sku":"watch-001","name":"Vintage Watch"}`; returns 201, or 400 for invalid input and 409 for a duplicate SKU.
- `GET /api/products/{sku}` — returns product or 404 if absent.
- `GET /api/products` — lists products sorted by SKU.

SKUs are case-insensitive and normalized to uppercase. Products are in memory and disappear on restart. Authentication, persistence and stock quantities are not implemented yet.

Run tests with `mvn verify`.

## Roadmap
- Java 21 and Spring Boot REST API
- PostgreSQL and database migrations
- Product and stock management
- Transactional order fulfillment and concurrency tests
- Authentication, authorization and audit logging
- Docker, OpenAPI and CI

Status: initial product catalog prototype. No production readiness claims.
