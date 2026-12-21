# StockFlow

[![Java CI](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml)

A Java 21 / Spring Boot application for exploring inventory and order management.

**Status:** Early development — Spring Boot application scaffold and context test. Inventory APIs and database persistence are planned, not implemented yet.

## Technology

- Java 21
- Spring Boot 3.5
- Maven
- JUnit / Spring Boot Test
- GitHub Actions

## Run locally

```sh
mvn spring-boot:run
```

Run the test suite: `mvn verify`.

## Roadmap

- Product catalog and stock management
- REST endpoints and PostgreSQL migrations
- Transactional order fulfillment and concurrency tests
- Authentication, audit logging and API documentation

## Contributing

See the [contribution guide](CONTRIBUTING.md) for local checks and pull request expectations.

## 日本語

StockFlowは、Java 21とSpring Bootを使って在庫・受注管理システムを構築する開発プロジェクトです。現在はアプリケーションの基盤とテストを用意している段階です。

今後は商品・在庫管理API、PostgreSQL、トランザクション処理、認証、監査ログを実装する予定です。

起動: `mvn spring-boot:run` ／ テスト: `mvn verify`
