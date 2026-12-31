# Admin panel API

Base path `/api/v1`, same origin as the panel. Every endpoint requires HTTP Basic. There is no CORS support.

## Pagination

All list endpoints accept `page` (zero-based, default `0`) and `size` (default `20`, `1` to `100`). Values out of range, or where `page * size` exceeds 2147483647, return `400`. Every list has this envelope:

```json
{ "items": [], "page": 0, "size": 20, "totalElements": 0, "totalPages": 0 }
```

A page past the end returns `200` with empty `items`.

## Endpoints

The blocks below show one element of `items`, except for `/me`.

### `GET /categories` (any role, ascending `id`)

```json
{ "id": 1, "name": "Tools" }
```

### `GET /products` (any role, ascending `id`)

Optional `q` (at most 64 characters, otherwise `400`) keeps products whose SKU or name contains it, ignoring case. `%` and `_` are ordinary characters. Paging applies to the filtered result.

```json
{ "id": 1, "sku": "SKU-1", "name": "Hammer", "categoryId": 1 }
```

### `GET /warehouses` (any role, ascending `id`)

```json
{ "id": 1, "code": "WH-1", "name": "Main" }
```

### `GET /warehouses/{id}/stocks` (any role, ascending `productId`)

`available` is `onHand - reserved`. An unknown warehouse returns `404`; a warehouse without stock returns an empty list. Optional `productId` limits the list to that product.

```json
{ "productId": 1, "sku": "SKU-1", "name": "Hammer", "onHand": 10, "reserved": 3, "available": 7 }
```

### `GET /orders` (any role, newest first)

`status` is `RESERVED` or `CANCELLED`. Order lines are in ascending `productId`.

```json
{ "id": 1, "warehouseId": 1, "status": "RESERVED", "items": [ { "productId": 1, "quantity": 3 } ] }
```

### `GET /audit-events` (`ADMIN` only, newest first)

```json
{
  "id": 1,
  "eventType": "ORDER_CREATED",
  "actor": "sales",
  "resourceType": "ORDER",
  "resourceId": "1",
  "occurredAt": "2026-12-31T00:00:00.123456Z"
}
```

- `eventType`: `CATEGORY_CREATED`, `WAREHOUSE_CREATED`, `PRODUCT_CREATED`, `STOCK_CHANGED`, `ORDER_CREATED`, `ORDER_CANCELLED`
- `resourceType`: `CATEGORY`, `WAREHOUSE`, `PRODUCT`, `STOCK`, `ORDER`
- `resourceId` is a string. For `STOCK` it is `"warehouseId:productId"`.
- `occurredAt` is an ISO-8601 UTC instant; the number of fraction digits varies.

### `GET /me` (any role, not paginated)

```json
{ "username": "admin", "roles": ["ADMIN"] }
```

Roles are `ADMIN`, `WAREHOUSE` or `SALES`. Use them to hide controls; the server enforces them regardless.

## Writes

| Request | Roles | Body | Success |
|---|---|---|---|
| `POST /categories` | `ADMIN` | `{"name":"Tools"}` | `201`, category |
| `POST /warehouses` | `ADMIN` | `{"code":"WH-1","name":"Main"}` | `201`, warehouse |
| `POST /products` | `ADMIN` | `{"sku":"SKU-1","name":"Hammer","categoryId":1}` | `201`, product |
| `PUT /warehouses/{warehouseId}/stocks/{productId}` | `WAREHOUSE`, `ADMIN` | `{"quantity":10}` | `200`, empty body |
| `POST /orders` | `SALES`, `ADMIN` | `{"warehouseId":1,"items":[{"productId":1,"quantity":3}]}` | `201`, order |
| `POST /orders/{id}/cancel` | `SALES`, `ADMIN` | none | `200`, order |

**Stock conflicts.** The stock `PUT` accepts an optional `expectedOnHand` (0 or more). If it differs from the current on-hand quantity (0 when there is no stock row), the response is `409` and nothing changes. Send the value the user saw when choosing the product; do not re-read it at submit time. Without the field, the quantity is overwritten.

**Order retries.** `POST /orders` accepts an optional `Idempotency-Key` header of 1 to 64 characters, scoped to the account. Repeating a key with the same warehouse and lines returns `201` with the existing order in its current state; with different content it returns `409`. A failed order does not consume the key. Keys do not expire.

## Errors

Every `4xx` and `5xx` response is `application/json` with exactly these fields:

```json
{ "status": 409, "error": "conflict", "message": "product sku already exists: X" }
```

| Status | `error` | Meaning |
|---|---|---|
| `400` | `bad_request` | Invalid request |
| `401` | `unauthorized` | Missing or wrong credentials, **or a missing or wrong CSRF token** |
| `403` | `forbidden` | The role is not allowed |
| `404` | `not_found` | Resource or route not found |
| `409` | `conflict` | Conflicts with existing data or available stock |

Any other status uses its lowercase snake-case name, for example `unsupported_media_type` or `internal_server_error`.

- Field validation failures list `field: reason` entries, sorted and joined by `; `, for example `code: must not be blank; name: must not be blank`.
- A `500` always has the message `An unexpected error occurred`.
- Branch on `status` or `error`. `message` is for people and its wording may change.

## Sending Basic auth from a browser

The server is stateless: there is no login endpoint or session. Send `Authorization` on every API request. To "log in", call `GET /me` with the entered credentials; `200` means they are valid. To log out, discard them.

- Keep the credentials in JavaScript memory only. Do not put them in `localStorage`, `sessionStorage`, cookies or URLs.
- Use HTTPS for anything other than loopback. Basic is only base64 encoding.
- Encode as UTF-8 before base64; `btoa` alone fails on non-Latin-1 passwords.
- A `401` response carries `WWW-Authenticate: Basic`, so some browsers may show their own credential dialog. If the user fills it in, the browser may cache those credentials and your log out cannot clear them.

## CSRF token for writes

Browsers send `Origin` on unsafe requests, so every `POST` and `PUT` from the panel needs the CSRF token:

1. Any API response sets the `XSRF-TOKEN` cookie if the browser does not have it yet. Calling `GET /me` at login is enough.
2. Read the cookie **immediately before each write** and send its value unchanged in the `X-XSRF-TOKEN` header.
3. Use `credentials: "same-origin"` so the cookie is sent. Both the cookie and the header are required.

The token is checked before the password, so a CSRF failure returns `401`, not `403`. If a write returns `401` but `GET /me` succeeds with the same credentials, re-read the cookie and check the header. Do not retry a write automatically in a loop.

```js
let authorization = null; // memory only

function setCredentials(username, password) {
  const bytes = new TextEncoder().encode(`${username}:${password}`);
  authorization = "Basic " + btoa(String.fromCharCode(...bytes));
}

function csrfToken() {
  const match = document.cookie.match(/(?:^|;\s*)XSRF-TOKEN=([^;]*)/);
  return match ? decodeURIComponent(match[1]) : null;
}

async function api(method, path, body) {
  const headers = { Authorization: authorization };
  if (method !== "GET") headers["X-XSRF-TOKEN"] = csrfToken();
  if (body !== undefined) headers["Content-Type"] = "application/json";

  const response = await fetch("/api/v1" + path, {
    method,
    headers,
    credentials: "same-origin",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) throw Object.assign(new Error("HTTP " + response.status), { status: response.status });
  const text = await response.text(); // the stock PUT has no body
  return text ? JSON.parse(text) : null;
}
```

The example assumes the application is served at the root context path.

## Serving the panel

Put static files in `src/main/resources/static/admin/`. They are served at `/admin/...` to anonymous `GET` requests, so they must contain no data and no secrets. Link to `/admin/index.html`: `/admin/` does not resolve to it. Do not map controllers under `/admin`.

The files are sent with this policy:

```
default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'
```

So: no inline `<script>`, `<style>`, `style="..."` or `on...=` handlers, no `data:` images, no web fonts and no third-party hosts. Handle form submits in JavaScript with `preventDefault()`. Insert API values with `textContent`, not `innerHTML`.
