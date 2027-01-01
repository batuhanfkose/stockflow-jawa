# Performance measurements

`src/test/java/com/stockflow/PerformanceMeasurementTest.java` measures the services against a real PostgreSQL. It reports numbers; it does not enforce any time limit. Assertions only check that the measured calls did the right thing.

## Run

```sh
mvn test -Dgroups=perf -DexcludedGroups=
```

The report is written to `target/perf-results.md`, replacing the previous one. `mvn -B verify` does not run the measurements: `pom.xml` excludes the `perf` tag by default, and `-DexcludedGroups=` clears that exclusion.

Requirements:

- JDK 21 and Maven. No Docker, sudo or installed PostgreSQL: [embedded-postgres](https://github.com/zonkyio/embedded-postgres) runs PostgreSQL 16 binaries from a Maven artifact. The first run has to download them.
- Linux, macOS or Windows on x86-64. Other architectures need the matching `embedded-postgres-binaries-*` dependency.
- A non-root user; PostgreSQL does not start as root.

## What is measured

| # | Subject | Reported |
|---|---|---|
| 1 | `OrderService.placeOrder` with 1, 10 and 100 items, one thread | Median and p95 after warm-up; Hibernate prepared statement count per order |
| 2 | 8 concurrent orders for the same 10 products, repeated in rounds | Median and p95 per order and per round; total time of the measured rounds |
| 3 | `PanelReadService.products` search with 10,000 and 200,000 products | Median and p95; `EXPLAIN (ANALYZE, BUFFERS)` of the generated page and count queries |
| 4 | `PanelReadService.auditEvents`, first and last page, over 200,000 seeded events plus those written by the run | Median and p95 |

The search uses three terms: one matching every product of the data set, one matching 0.1% of them and one matching none.

The report also records the CPU count, Java and PostgreSQL versions and the main server settings. Warm-up and sample counts are constants at the top of the test.

## Reading the results

- Services are called directly. HTTP, JSON, Spring Security filters and password hashing are not included.
- Orders are placed without an `Idempotency-Key`.
- The statement count comes from Hibernate statistics, so statements sent through `JdbcTemplate` (the audit insert) are not in it. Statistics collection itself adds a little overhead to the timings.
- `fsync` and `synchronous_commit` are on. The database runs on the same machine, in a temporary directory: network latency is absent, and if that directory is memory-backed, commits are cheaper than on a disk.
- Data sets are synthetic and caches are warm. Compare runs from the same machine; do not treat the numbers as production capacity.

## Recorded run (1 January 2027)

2 vCPU server, Java 21, embedded PostgreSQL 16.6, `fsync` and `synchronous_commit` on. Services are called directly (no HTTP or security layer). One run; treat the numbers as indicative.

| Case | Median | p95 |
|---|---:|---:|
| Order, 1 item (5 Hibernate statements) | 14.8 ms | 22.5 ms |
| Order, 10 items (32 statements) | 24.7 ms | 43.7 ms |
| Order, 100 items (302 statements) | 360.5 ms | 468.8 ms |
| 8 concurrent orders, same 10 products (per order) | 75.8 ms | 144.3 ms |
| Product search, 200k products, no match | 902 ms | 1005 ms |
| Audit list, first page / last page of 200k rows | 36 / 125 ms | 43 / 140 ms |

Observations: statements grow as about 3 per order line, and `lower(...) like '%q%'` has no usable index, so search and its count scan the table. Neither is changed yet.
