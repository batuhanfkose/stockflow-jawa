# StockFlow

AI-assisted Java portfolio project for inventory and order management. Automated contributions are explicitly identified and reviewed before merging.

## Current API (development prototype)

Run with Java 21: `mvn spring-boot:run`.

- `POST /api/products` — body: `{"sku":"watch-001","name":"Vintage Watch"}`; returns 201, or 400 for invalid input and 409 for a duplicate SKU.
- `GET /api/products/{sku}` — returns product or 404 if absent.
- `GET /api/products?q=watch` — optional case-insensitive search by SKU or name; records sorted by SKU.
- `PUT /api/products/{sku}` — body: `{"name":"New name"}`; renames an existing product without changing its SKU.
- `GET /api/products/{sku}/stock` — returns `{"quantity":0}` for a new product.
- `POST /api/products/{sku}/stock/receipts` — body: `{"quantity":10}`; adds stock.
- `POST /api/products/{sku}/stock/issues` — body: `{"quantity":3}`; deducts stock or returns 409 for insufficient stock.
- `GET /api/products/{sku}/stock/movements` — up to 100 most recent successful movements, newest first, including UTC timestamp and resulting balance.

- `POST /api/stock/batch-issues` — body: `{"lines":[{"sku":"W-1","quantity":2},{"sku":"W-2","quantity":1}]}`; returns a map of normalized SKUs to resulting balances. Accepts 1–100 lines. Repeated SKUs are combined before validation. If any line is invalid, refers to an unknown product or exceeds available stock, no stock or history changes. Batch operations are atomic only in this in-memory process, not persistent or idempotent.

### Example inventory lifecycle

```bash
curl -X POST localhost:8080/api/products -H 'Content-Type: application/json' -d '{"sku":"W-1","name":"Watch"}'
curl -X POST localhost:8080/api/products/W-1/stock/receipts -H 'Content-Type: application/json' -d '{"quantity":10}'
curl -X POST localhost:8080/api/products/W-1/stock/issues -H 'Content-Type: application/json' -d '{"quantity":3}'
curl localhost:8080/api/products/W-1/stock
# {"quantity":7}
```

Adjustments require a positive whole number within the signed 64-bit range. Invalid quantities return 400, unknown products 404, insufficient stock or balance overflow 409. Failed adjustments do not add a movement or change a balance. Concurrent requests within a single process are serialized for stock updates. Retrying a successful receipt or issue can apply it again: idempotency is not yet supported.

SKUs are case-insensitive and normalized to uppercase. Products, balances and recent movement history are in memory and disappear on restart. This is a single-process prototype with no authentication, persistence, durable audit log or distributed transaction guarantee. Do not expose it to untrusted clients.

Run tests with `mvn verify`.

## Roadmap
- Java 21 and Spring Boot REST API
- PostgreSQL and database migrations
- Product and stock management
- Transactional order fulfillment and concurrency tests
- Authentication, authorization and audit logging
- Docker, OpenAPI and CI

Status: initial product catalog and stock ledger prototype. No production readiness claims.
