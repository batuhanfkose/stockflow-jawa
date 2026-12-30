# StockFlow — Architecture and interview notes

## Architecture

Java 21 / Spring Boot 3.5.8 modular monolith. Controllers validate the HTTP contract; application services define transaction boundaries; JPA repositories persist state; Flyway owns the schema, and Hibernate validates it. PostgreSQL is the runtime database; H2 is a fast test database, not a substitute for PostgreSQL concurrency verification.

```mermaid
erDiagram
    CATEGORY ||--o{ PRODUCT : categorizes
    WAREHOUSE ||--o{ INVENTORY_STOCK : holds
    PRODUCT ||--o{ INVENTORY_STOCK : stocked_as
    WAREHOUSE ||--o{ CUSTOMER_ORDER : fulfills
    CUSTOMER_ORDER ||--|{ ORDER_ITEM : contains
    PRODUCT ||--o{ ORDER_ITEM : reserved_as
```

This diagram illustrates the intended domain relationships, not table names or a guarantee of rollout.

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
