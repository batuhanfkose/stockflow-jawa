# StockFlow — Architecture and interview notes

## Architecture

Java 21 / Spring Boot 3.5.8 modular monolith. Controllers validate the HTTP contract; application services define transaction boundaries; JPA repositories persist state; Flyway owns the schema, and Hibernate validates it. PostgreSQL is the runtime database; H2 is a fast test database, not a substitute for PostgreSQL concurrency verification.

## Components

```mermaid
flowchart LR
    client["API client / admin panel"] --> security["Spring Security filters"]
    security --> controllers["Controllers: catalog, inventory, orders, panel"]
    controllers --> services["CatalogService, InventoryService, OrderService, PanelReadService"]
    services --> jpa["JPA repositories"]
    services --> audit["AuditRecorder"]
    services -- "panel reads (JDBC)" --> db[("PostgreSQL")]
    jpa --> db
    audit -- "JDBC insert" --> db
    flyway["Flyway migrations"] --> db
```

## Data model

The tables created by migrations V1–V5. Every column is `NOT NULL` except `audit_events.old_quantity`, `audit_events.new_quantity` (set only for `STOCK_CHANGED`) and `order_idempotency_keys.order_id` (empty only inside the creating transaction).

```mermaid
erDiagram
    categories ||--o{ products : category_id
    warehouses ||--o{ stocks : warehouse_id
    products ||--o{ stocks : product_id
    warehouses ||--o{ orders : warehouse_id
    orders ||--o{ order_items : order_id
    products ||--o{ order_items : product_id

    categories {
        bigint id PK
        varchar name "length 120"
    }
    products {
        bigint id PK
        varchar sku UK "length 64"
        varchar name "length 200"
        bigint category_id FK
    }
    warehouses {
        bigint id PK
        varchar code UK "length 32"
        varchar name "length 120"
    }
    stocks {
        bigint id PK
        bigint warehouse_id FK, UK "unique with product_id"
        bigint product_id FK, UK "unique with warehouse_id"
        int on_hand_quantity "0 or more"
        int reserved_quantity "0 to on_hand_quantity"
    }
    orders {
        bigint id PK
        bigint warehouse_id FK
        varchar status "length 16, RESERVED or CANCELLED"
    }
    order_items {
        bigint id PK
        bigint order_id FK, UK "unique with product_id"
        bigint product_id FK, UK "unique with order_id"
        int quantity "greater than 0"
    }
    audit_events {
        bigint id PK
        varchar event_type "length 64"
        varchar actor "length 128"
        varchar resource_type "length 32"
        varchar resource_id "length 64"
        timestamptz occurred_at
        int old_quantity
        int new_quantity
    }
    orders ||--o| order_idempotency_keys : order_id
    order_idempotency_keys {
        varchar actor PK "length 128"
        varchar idem_key PK "length 64"
        char request_hash "SHA-256 hex"
        bigint order_id FK
    }
```

- The database allows an order without lines. Only the application requires at least one.
- `audit_events` has no foreign keys. It refers to resources by type and ID, and is indexed on `(resource_type, resource_id)`.

## Transaction boundaries

Each service method below is one database transaction. `AuditRecorder` requires an existing transaction, so the audit row commits or rolls back with the change.

| Operation | Inside the transaction |
|---|---|
| `CatalogService` create category, warehouse, product | checks, insert, audit |
| `InventoryService.setQuantity` | existence checks, lock the stock row if it exists, compare `expectedOnHand` if given, save, audit |
| `OrderService.placeOrder` | claim the idempotency key if given, lock stock rows in ascending product ID, reserve, insert order and lines, audit |
| `OrderService.cancelOrder` | lock the order, then its stock rows in ascending product ID, release, mark cancelled, audit |
| `PanelReadService` | read-only |

Cancelling an already cancelled order returns it without touching stock or writing an audit event.

## Error flow

```mermaid
flowchart TD
    request["Request"] --> firewall{"Security firewall"}
    firewall -- rejected --> error["/error: ApiErrorController"]
    firewall --> auth{"Authentication, CSRF, role"}
    auth -- "401 or 403" --> handlers["JsonAuthenticationEntryPoint / JsonAccessDeniedHandler"]
    auth --> mvc["Controller and service"]
    mvc -- exception --> advice["ApiExceptionHandler"]
    error --> body["application/json: status, error, message"]
    handlers --> body
    advice --> body
```

Domain exceptions carry their own messages. Database and framework exception messages are never returned. A `500` has a fixed message and the cause is logged. The format is described in [Admin panel API](panel-api.md#errors).

## CI/CD

```mermaid
flowchart LR
    test["test: automation tests, mvn -B verify"] --> compose["compose: PostgreSQL smoke test"]
    test --> publish["publish: GHCR image"]
    compose --> publish
```

`test` and `compose` run on every push and pull request. `publish` runs only for a push to `main`, after both pass, and pushes `ghcr.io/<owner>/<repository>` tagged `sha-<commit>` and `latest`. Nothing is deployed to a server.

## Questions to practice

1. **Why not `synchronized` for inventory?** It protects only one JVM. PostgreSQL row locks coordinate multiple app instances using the same database.
2. **Why lock rows in a stable order?** If two orders reference the same products in reverse input order, a stable acquisition order avoids that class of deadlock.
3. **What does rollback guarantee?** Order persistence and stock updates must share one transaction; failed checks must not leave a partial reservation.
4. **How do you make cancellation idempotent?** Lock the order row, check its state, release stock and transition to cancelled in the same transaction. A repeated request sees the terminal state and returns without restoring twice.
5. **How do you prove it?** Start with competing clients that together request more than exists. Check both HTTP results **and** the final inventory. Repeat against PostgreSQL, not just H2.
6. **What does validation miss?** Requests can race between validation and writes. Unique/check/FK constraints and database synchronization enforce final invariants.
7. **What are security acceptance gates?** Explicit roles, deny by default, verified authentication, rejected unauthorized changes, auditable state transitions, and no credentials in code or logs.
8. **What is still needed before production?** A reviewed deployment/authentication model, backup and recovery tests, operational monitoring and capacity measurements; a passing demo or CI does not establish those.

## Practice

Draw the reservation and cancellation transaction boundaries without looking at the code. Then explain which failure each test would catch and what would remain unproven.
