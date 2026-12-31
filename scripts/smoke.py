#!/usr/bin/env python3
"""PostgreSQL smoke test against a running StockFlow instance.

Needs STOCKFLOW_SECURITY_ADMIN_PASSWORD. STOCKFLOW_URL defaults to http://127.0.0.1:8080.
It creates its own uniquely named data, so run it only against a disposable database.
"""
import base64
import concurrent.futures
import json
import os
import threading
import time
import urllib.error
import urllib.request

ROOT = os.getenv("STOCKFLOW_URL", "http://127.0.0.1:8080") + "/api/v1"
AUTH = "Basic " + base64.b64encode(
    ("admin:" + os.environ["STOCKFLOW_SECURITY_ADMIN_PASSWORD"]).encode()).decode()


def req(method, path, payload=None, authenticated=True, extra_headers=None):
    body = json.dumps(payload).encode() if payload is not None else None
    headers = {"Content-Type": "application/json", **(extra_headers or {})}
    if authenticated:
        headers["Authorization"] = AUTH
    request = urllib.request.Request(ROOT + path, data=body, method=method, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            data = response.read()
            return response.status, json.loads(data) if data else None
    except urllib.error.HTTPError as error:
        return error.code, json.loads(error.read())


def created(route, payload):
    code, data = req("POST", route, payload)
    assert code == 201, (code, data)
    return data["id"]


def main():
    nonce = str(time.time_ns())
    assert req("GET", "/products/1", authenticated=False) == (
        401, {"status": 401, "error": "unauthorized", "message": "Authentication required"})
    category = created("/categories", {"name": "Category " + nonce})
    warehouse = created("/warehouses", {"code": "W" + nonce, "name": "Warehouse"})
    first = created("/products", {"sku": "S" + nonce, "name": "Product", "categoryId": category})
    second = created("/products", {"sku": "X" + nonce, "name": "Other", "categoryId": category})
    stock = f"/warehouses/{warehouse}/stocks/{first}"
    other = f"/warehouses/{warehouse}/stocks/{second}"
    assert req("PUT", stock, {"quantity": 5})[0] == 200
    assert req("PUT", other, {"quantity": 1})[0] == 200

    mixed = {"warehouseId": warehouse, "items": [
        {"productId": first, "quantity": 2}, {"productId": second, "quantity": 2}]}
    assert req("POST", "/orders", mixed) == (409, {
        "status": 409, "error": "conflict",
        "message": f"insufficient stock for product {second}: available 1, requested 2"})
    assert req("GET", stock) == (200, {"available": 5})
    assert req("GET", other) == (200, {"available": 1})

    barrier = threading.Barrier(2)

    def buy(_):
        barrier.wait(timeout=5)
        return req("POST", "/orders", {"warehouseId": warehouse,
                                       "items": [{"productId": first, "quantity": 4}]})

    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        results = list(pool.map(buy, range(2)))
    assert sorted(code for code, _ in results) == [201, 409], results
    assert req("GET", stock) == (200, {"available": 1})

    order = next(data["id"] for code, data in results if code == 201)
    assert [req("POST", f"/orders/{order}/cancel")[0] for _ in range(2)] == [200, 200]
    assert req("GET", stock) == (200, {"available": 5})

    stock_conflict(stock)
    idempotency(nonce, warehouse, first, stock)
    print("PASS: 401 without auth, multi-item rollback, concurrent 201/409, idempotent cancel, "
          "stale stock 409, idempotent order")


def concurrently(*calls):
    barrier = threading.Barrier(len(calls))

    def run(call):
        barrier.wait(timeout=5)
        return call()

    with concurrent.futures.ThreadPoolExecutor(len(calls)) as pool:
        return list(pool.map(run, calls))


def stock_conflict(stock):
    assert req("PUT", stock, {"quantity": 10})[0] == 200
    results = concurrently(
        lambda: req("PUT", stock, {"quantity": 15, "expectedOnHand": 10}),
        lambda: req("PUT", stock, {"quantity": 13, "expectedOnHand": 10}))
    assert sorted(code for code, _ in results) == [200, 409], results


def idempotency(nonce, warehouse, product, stock):
    def order(key, quantity):
        return req("POST", "/orders",
                   {"warehouseId": warehouse, "items": [{"productId": product, "quantity": quantity}]},
                   extra_headers={"Idempotency-Key": key})

    assert req("PUT", stock, {"quantity": 5})[0] == 200
    key = "same-" + nonce
    results = concurrently(lambda: order(key, 2), lambda: order(key, 2))
    assert [code for code, _ in results] == [201, 201], results
    order_id = results[0][1]["id"]
    assert results[1][1]["id"] == order_id, results
    assert req("GET", stock) == (200, {"available": 3})
    events = req("GET", "/audit-events?size=100")[1]["items"]
    assert sum(1 for event in events
               if event["eventType"] == "ORDER_CREATED" and event["resourceId"] == str(order_id)) == 1
    assert order(key, 1)[0] == 409

    retry = "retry-" + nonce
    assert order(retry, 4)[0] == 409
    assert req("PUT", stock, {"quantity": 6})[0] == 200
    assert order(retry, 4)[0] == 201
    assert req("GET", stock) == (200, {"available": 0})


if __name__ == "__main__":
    main()
