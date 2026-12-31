# StockFlow

[![Java CI](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml)

Java 21 / Spring Boot inventory and order API. PostgreSQL stores the catalog, on-hand/reserved inventory, and orders; Flyway owns the schema and JPA validates it at startup.

## Run with PostgreSQL

Install JDK 21, Maven and PostgreSQL 16. Create an empty, application-owned database. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` in your local environment. Never commit credentials.

```sh
mvn -B verify
mvn spring-boot:run
```

For a local database only, set `STOCKFLOW_DB_PASSWORD` and run `docker compose up -d postgres`.

## Run with Docker Compose

Set `STOCKFLOW_DB_PASSWORD` and the account passwords you need (see [Authentication](#authentication)) in your shell or an untracked `.env` file, then:

```sh
docker compose up -d --build
```

The app listens on `127.0.0.1:8080` and PostgreSQL on `127.0.0.1:5432`; neither is published beyond loopback. No secret has a default. Anonymous access is limited to `GET /actuator/health` (status without details) and static files under `/admin/**`. The image build skips tests. CI builds both services, waits for them to be healthy and runs `scripts/smoke.py` (authentication, rollback, concurrent orders, repeated cancellation) against PostgreSQL.

### Demo data (opt-in)

```sh
STOCKFLOW_PROFILES=demo docker compose up -d --build
# without Docker
SPRING_PROFILES_ACTIVE=demo mvn spring-boot:run
```

The `demo` profile adds one category, a warehouse (`DEMO-WH`), a product (`DEMO-SKU-1`) and 100 units of stock, audited as `demo-seed`. It is skipped if `DEMO-WH` already exists. Normal startup never seeds. Seeded rows stay in the database after you turn the profile off; use it only with a disposable database.

## API documentation

Swagger UI is at `/swagger-ui.html` and the OpenAPI document at `/v3/api-docs`. Both require the `admin` account (HTTP Basic).

## Authentication

Set `STOCKFLOW_SECURITY_ADMIN_PASSWORD`, `STOCKFLOW_SECURITY_WAREHOUSE_PASSWORD`, and/or `STOCKFLOW_SECURITY_SALES_PASSWORD` to enable the matching `admin`, `warehouse`, and `sales` HTTP Basic accounts. No accounts are enabled by default. Authenticated users can read inventory; catalog writes require `ADMIN`, stock adjustments require `WAREHOUSE` or `ADMIN`, and order writes require `SALES` or `ADMIN`. Use HTTPS for any non-loopback client; these bootstrap accounts are not a production identity provider.

## API overview

- `POST /api/v1/categories`, `POST /api/v1/warehouses`, `POST /api/v1/products`, `GET /api/v1/products/{id}`
- `PUT /api/v1/warehouses/{warehouseId}/stocks/{productId}` sets on-hand quantity without consuming reservations. `GET` reads available quantity.
- `POST /api/v1/orders` creates and reserves in one transaction. `POST /api/v1/orders/{id}/cancel` returns stock exactly once.
- Paginated reads for an admin panel (categories, products, warehouses, stocks, orders, audit events) and `GET /api/v1/me`: see [Admin panel API](docs/panel-api.md)

An order that exceeds availability returns `409`. A failed line rolls back the full order. Catalog creation, stock changes, order creation and cancellation write an audit event (actor, type, resource, time) in the same transaction; only `ADMIN` can read them. Production deployment is not implemented. See [Engineering notes](docs/architecture.md) for transaction boundaries and test scope.

## Admin panel

Open `/admin/index.html` and sign in with a configured account. The static panel covers the catalog, warehouse stock, orders and (for `ADMIN`) the audit log; the server enforces every role. Swagger UI is at `/swagger-ui.html` for `ADMIN`. API shapes: [panel API](docs/panel-api.md).

## 日本語

StockFlowは、Java 21とSpring Bootで実装した在庫・受注管理APIです。商品・カテゴリ・倉庫・在庫・注文をPostgreSQLに保存し、Flywayでスキーマを管理します。注文は在庫の引当と同一トランザクションで処理され、在庫不足の場合はロールバックされます。注文の取消を複数回行っても、在庫は一度だけ戻ります。

JDK 21、MavenとPostgreSQL 16を用意し、上記の環境変数を設定してください。認証はロール別のHTTP Basicで、パスワード未設定のアカウントは無効です。起動は `mvn spring-boot:run`、テストは `mvn -B verify` です。

Docker Composeを使う場合は、`STOCKFLOW_DB_PASSWORD` と必要なアカウントのパスワードを設定して `docker compose up -d --build` を実行します。アプリとPostgreSQLはループバック（`127.0.0.1`）にのみ公開され、シークレットの既定値はありません。匿名でアクセスできるのは `GET /actuator/health`（状態のみ）と `/admin/**` の静的ファイルだけです。CIで両サービスをビルドし、正常起動を確認したうえで `scripts/smoke.py`（認証、ロールバック、同時注文、取消の再実行）をPostgreSQLに対して実行しています。

デモデータは `demo` プロファイルを明示した場合だけ投入されます（`STOCKFLOW_PROFILES=demo docker compose up -d --build`、または `SPRING_PROFILES_ACTIVE=demo mvn spring-boot:run`）。`DEMO-WH` が既にあれば何も追加しません。データはプロファイルを外しても残るため、破棄できるデータベースで使用してください。

APIドキュメントはSwagger UI（`/swagger-ui.html`）とOpenAPI（`/v3/api-docs`）で、どちらも `admin` アカウントが必要です。

カタログ登録、在庫変更、注文の作成と取消は、同一トランザクションで監査イベントを記録します。監査イベントを参照できるのは `ADMIN` のみです（[管理パネルAPI](docs/panel-api.md)）。本番デプロイは未実装です。

管理画面は `/admin/index.html` です。カタログ、倉庫の在庫、注文、監査ログ（`ADMIN` のみ）を操作できます。権限はサーバー側で確認します。

[Contribution guide](CONTRIBUTING.md)
