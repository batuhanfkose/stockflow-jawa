# StockFlow

[![Java CI](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/batuhanfkose/stockflow-jawa/actions/workflows/ci.yml)

Java 21 / Spring Boot inventory and order API. PostgreSQL stores the catalog, on-hand/reserved inventory, and orders; Flyway owns the schema and JPA validates it at startup.

## Run with PostgreSQL

Install JDK 21, Maven and PostgreSQL 16. Create an empty, application-owned database. Set `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, and `SPRING_DATASOURCE_PASSWORD` in your local environment. Never commit credentials.

```sh
mvn -B verify
mvn spring-boot:run
```

For a local database only, set `STOCKFLOW_DB_PASSWORD` and run `docker compose up -d postgres`. Connect with `SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/stockflow`, `SPRING_DATASOURCE_USERNAME=stockflow`, and the same password in `SPRING_DATASOURCE_PASSWORD`.

## Tests

`mvn -B verify` uses in-memory H2, not your configured database.

- Unit tests (JUnit and Mockito, no Spring context): domain rules, services, audit, CSRF matching and error mapping.
- Integration tests (Spring context with H2): API, security, reservation, audit, panel and error contracts.
- Smoke test (`scripts/smoke.py`): a running Compose stack on PostgreSQL.
- Automation tests: `python3 -m unittest discover -s automation -p 'test_*.py'`.

## Container image

After tests and the smoke test pass on a push to `main`, CI publishes `ghcr.io/batuhanfkose/stockflow-jawa`, tagged `sha-<commit>` and `latest`. There is no server deployment.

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
- `PUT /api/v1/warehouses/{warehouseId}/stocks/{productId}` sets on-hand quantity without consuming reservations; an optional `expectedOnHand` returns `409` if the quantity has changed. `GET` reads available quantity.
- `POST /api/v1/orders` creates and reserves in one transaction; an optional `Idempotency-Key` header makes retries safe. `POST /api/v1/orders/{id}/cancel` returns stock exactly once.
- Paginated reads for an admin panel (categories, products, warehouses, stocks, orders, audit events) and `GET /api/v1/me`: see [Admin panel API](docs/panel-api.md)

An order that exceeds availability returns `409`. A failed line rolls back the full order. Catalog creation, stock changes, order creation and cancellation write an audit event (actor, type, resource, time) in the same transaction; only `ADMIN` can read them. Production deployment is not implemented. See [Engineering notes](docs/architecture.md) for the data model, transaction boundaries and CI/CD.

### Errors

Every `4xx` and `5xx` response is `application/json` with exactly `status`, `error` and `message`:

```json
{"status":409,"error":"conflict","message":"product sku already exists: X"}
```

Codes and messages are listed in [Admin panel API](docs/panel-api.md#errors).

## Admin panel

Open `/admin/index.html` and sign in with a configured account. The static panel covers the catalog, warehouse stock, orders and (for `ADMIN`) the audit log; the server enforces every role. Swagger UI is at `/swagger-ui.html` for `ADMIN`. API shapes: [panel API](docs/panel-api.md).

## 日本語

StockFlowは、Java 21とSpring Bootで実装した在庫・受注管理APIです。商品・カテゴリ・倉庫・在庫・注文をPostgreSQLに保存し、Flywayでスキーマを管理し、起動時にJPAがスキーマを検証します。注文は在庫の引当と同一トランザクションで処理され、在庫不足の場合はロールバックされます。注文の取消を複数回行っても、在庫は一度だけ戻ります。

### PostgreSQLで実行

JDK 21、Maven、PostgreSQL 16をインストールし、アプリ専用の空のデータベースを作成します。`SPRING_DATASOURCE_URL`、`SPRING_DATASOURCE_USERNAME`、`SPRING_DATASOURCE_PASSWORD` をローカル環境に設定してください。認証情報はコミットしないでください。

```sh
mvn -B verify
mvn spring-boot:run
```

ローカルのデータベースだけが必要な場合は、`STOCKFLOW_DB_PASSWORD` を設定して `docker compose up -d postgres` を実行します。接続には `SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:5432/stockflow`、`SPRING_DATASOURCE_USERNAME=stockflow` を使い、`SPRING_DATASOURCE_PASSWORD` に同じパスワードを設定します。

### テスト

`mvn -B verify` は設定したデータベースではなく、インメモリのH2を使います。

- 単体テスト（JUnitとMockito、Springコンテキストなし）：ドメインルール、サービス、監査、CSRF判定、エラー変換。
- 結合テスト（H2を使うSpringコンテキスト）：API、セキュリティ、引当、監査、管理パネル、エラーの各仕様。
- スモークテスト（`scripts/smoke.py`）：PostgreSQLを使う起動中のCompose環境。
- 自動化テスト：`python3 -m unittest discover -s automation -p 'test_*.py'`。

### コンテナイメージ

`main` へのプッシュでテストとスモークテストが成功すると、CIが `ghcr.io/batuhanfkose/stockflow-jawa` を `sha-<commit>` と `latest` のタグで公開します。サーバーへのデプロイは行いません。

### Docker Composeで実行

シェルまたはGit管理外の `.env` ファイルに `STOCKFLOW_DB_PASSWORD` と必要なアカウントのパスワードを設定して、次を実行します。

```sh
docker compose up -d --build
```

アプリは `127.0.0.1:8080`、PostgreSQLは `127.0.0.1:5432` で待ち受け、ループバック以外には公開されません。シークレットの既定値はありません。匿名でアクセスできるのは `GET /actuator/health`（状態のみ）と `/admin/**` の静的ファイルだけです。イメージのビルドではテストを実行しません。CIは両サービスをビルドし、正常起動を確認したうえで `scripts/smoke.py`（認証、ロールバック、同時注文、取消の再実行）をPostgreSQLに対して実行します。

### デモデータ（任意）

```sh
STOCKFLOW_PROFILES=demo docker compose up -d --build
# Dockerを使わない場合
SPRING_PROFILES_ACTIVE=demo mvn spring-boot:run
```

`demo` プロファイルは、カテゴリ1件、倉庫（`DEMO-WH`）、商品（`DEMO-SKU-1`）、在庫100個を追加し、`demo-seed` として監査に記録します。`DEMO-WH` が既にあれば何も追加しません。通常の起動ではデモデータを投入しません。データはプロファイルを外しても残るため、破棄できるデータベースでのみ使用してください。

### APIドキュメント

Swagger UIは `/swagger-ui.html`、OpenAPIドキュメントは `/v3/api-docs` です。どちらも `admin` アカウント（HTTP Basic）が必要です。

### 認証と権限

`STOCKFLOW_SECURITY_ADMIN_PASSWORD`、`STOCKFLOW_SECURITY_WAREHOUSE_PASSWORD`、`STOCKFLOW_SECURITY_SALES_PASSWORD` を設定すると、それぞれ `admin`、`warehouse`、`sales` のHTTP Basicアカウントが有効になります。既定で有効なアカウントはありません。認証済みユーザーは在庫を参照できます。カタログの登録には `ADMIN`、在庫の調整には `WAREHOUSE` または `ADMIN`、注文の作成と取消には `SALES` または `ADMIN` が必要です。**ループバック以外のクライアントには必ずHTTPSを使用してください。** これらの初期アカウントは本番向けのIDプロバイダーではありません。

### API一覧

- `POST /api/v1/categories`、`POST /api/v1/warehouses`、`POST /api/v1/products`、`GET /api/v1/products/{id}`
- `PUT /api/v1/warehouses/{warehouseId}/stocks/{productId}` は、引当を消費せずに手持ち数量を設定します。任意の `expectedOnHand` を指定すると、数量が変わっていた場合は `409` を返します。`GET` は利用可能数量を返します。
- `POST /api/v1/orders` は、注文の作成と引当を1つのトランザクションで行います。任意の `Idempotency-Key` ヘッダーで安全に再試行できます。`POST /api/v1/orders/{id}/cancel` は在庫を一度だけ戻します。
- 管理パネル向けのページ付き参照（カテゴリ、商品、倉庫、在庫、注文、監査イベント）と `GET /api/v1/me`：[管理パネルAPI](docs/panel-api.md)

利用可能数量を超える注文は `409` になります。1つの明細が失敗すると注文全体がロールバックされます。カタログ登録、在庫変更、注文の作成と取消は、同一トランザクションで監査イベント（実行者、種類、対象、日時）を記録します。監査イベントを参照できるのは `ADMIN` のみです。本番デプロイは未実装です。データモデル、トランザクション境界、CI/CDは[設計ノート](docs/architecture.md)を参照してください。

### エラー

すべての `4xx` と `5xx` の応答は `application/json` で、フィールドは `status`、`error`、`message` の3つだけです。

```json
{"status":409,"error":"conflict","message":"product sku already exists: X"}
```

コードとメッセージの一覧は[管理パネルAPI](docs/panel-api.md#errors)を参照してください。

### 管理画面

`/admin/index.html` を開き、設定済みのアカウントでサインインします。静的な管理画面でカタログ、倉庫の在庫、注文、監査ログ（`ADMIN` のみ）を扱います。権限はすべてサーバー側で確認します。`ADMIN` はSwagger UI（`/swagger-ui.html`）も利用できます。APIの形式は[管理パネルAPI](docs/panel-api.md)を参照してください。

[Contribution guide](CONTRIBUTING.md)
