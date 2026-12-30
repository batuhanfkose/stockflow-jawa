# StockFlow

[![Java CI](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml)

Java 21 / Spring Boot inventory and order API. PostgreSQL stores the catalog, on-hand/reserved inventory, and orders; Flyway owns the schema and JPA validates it at startup.

## Run with PostgreSQL

Install JDK 21, Maven and PostgreSQL 16. Create an empty, application-owned database. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` in your local environment. Never commit credentials.

```sh
mvn -B verify
mvn spring-boot:run
```

## API overview

- `POST /api/v1/categories`, `POST /api/v1/warehouses`, `POST /api/v1/products`, `GET /api/v1/products/{id}`
- `PUT /api/v1/warehouses/{warehouseId}/stocks/{productId}` sets on-hand quantity without consuming reservations. `GET` reads available quantity.
- `POST /api/v1/orders` creates and reserves in one transaction. `POST /api/v1/orders/{id}/cancel` returns stock exactly once.

An order that exceeds availability returns `409`. A failed line rolls back the full order. Test scope, architecture and production boundaries: [Engineering notes](docs/architecture.md).

## 日本語

StockFlowは、Java 21とSpring Bootで実装した在庫・受注管理APIです。商品・カテゴリ・倉庫・在庫・注文をPostgreSQLに保存し、Flywayでスキーマを管理します。注文は在庫の引当と同一トランザクションで処理され、在庫不足の場合はロールバックされます。注文の取消を複数回行っても、在庫は一度だけ戻ります。

JDK 21、MavenとPostgreSQL 16を用意し、上記の環境変数を設定してください。起動は `mvn spring-boot:run`、テストは `mvn -B verify` です。本番環境への導入を保証するものではありません。

[Contribution guide](CONTRIBUTING.md)
