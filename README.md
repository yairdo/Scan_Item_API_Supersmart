# Supersmart Scan & Go: Scan Item API

A Spring Boot 3 / Java 17 / JPA service that implements one endpoint: **scan a product into an existing cart**.
It covers branch pricing, weighted (scale) barcodes, promotions, idempotent retries, and correctness with several
instances (pods) running against one shared PostgreSQL database.

| Deliverable | Where |
|---|---|
| Code that runs with one command, and passing tests | `./mvnw spring-boot:run`, `./mvnw test` (see [Run it](#run-it)) |
| Data model, layers, decisions and alternatives, assumptions, out of scope, production notes | this README |
| Tools used and corrections made to the AI | [AI_USAGE.md](AI_USAGE.md) |
| AI session transcript | [ai-session/transcript.md](ai-session/transcript.md) |
| Commit history | `git log` |

---

## Run it

Requires Java 17+. Run from the folder that contains `pom.xml`. Nothing else is needed: no PostgreSQL install, no Docker.

| What | Command |
|---|---|
| **Run the app** (port 8080) | `./mvnw spring-boot:run` |
| Run all tests (unit + integration on real PostgreSQL) | `./mvnw test` |
| Smoke-test the running app end to end (46 checks) | `powershell -ExecutionPolicy Bypass -File ./scripts/smoke-test.ps1` |
| PostgreSQL + **two** app instances (pods) on one DB | `docker compose up --build` → pod 1 on `:8080`, pod 2 on `:8081` |
| Smoke-test both pods | `powershell -ExecutionPolicy Bypass -File ./scripts/smoke-test.ps1 -SecondBaseUrl http://localhost:8081` |

How `./mvnw spring-boot:run` finds a database:
* With **`DB_URL` set** (plus `DB_USER` / `DB_PASSWORD`), it connects to that PostgreSQL.
* With **no `DB_URL`**, it starts an **embedded PostgreSQL** in-process and logs its URL. Data is discarded on exit,
  and the seed data is loaded fresh each run. Stop the app with Ctrl+C so the embedded database shuts down too.

The embedded database comes from real PostgreSQL binaries ([zonky embedded-postgres](https://github.com/zonkyio/embedded-postgres)),
also used by the tests. They give the same guarantees as Testcontainers (a real engine with real row locks and
`LISTEN/NOTIFY`) without a Docker daemon. The library is **excluded from the packaged jar and the Docker image**, so
there the embedded mode cannot activate, and a missing `DB_URL` fails at startup.

### Health probes (Kubernetes)

| Endpoint | Meaning |
|---|---|
| `/actuator/health/liveness` | The process is alive. Does **not** check the DB: a DB outage must not make Kubernetes restart every pod |
| `/actuator/health/readiness` | Ready for traffic. **Includes the DB**: a pod that cannot reach it gets no scans |
| `/actuator/health` | Everything, including `priceListener` (cache invalidation). An alerting signal, not part of either probe |

`server.shutdown=graceful`: when Kubernetes stops a pod, scans already in progress are allowed to finish.

### Try it

The smoke-test script above covers every requirement. For a single request:

```bash
# seeded carts: 1111...  OPEN (branch 1) | 2222...  CHECKOUT_IN_PROGRESS (branch 1) | 3333...  OPEN (branch 2)
curl -X POST localhost:8080/carts/11111111-1111-1111-1111-111111111111/items \
     -H 'Content-Type: application/json' -H "Idempotency-Key: $(uuidgen)" \
     -d '{"barcode": "2001234012508"}'
```

```json
{
  "cartId": "11111111-1111-1111-1111-111111111111",
  "cartVersion": 1,
  "line": { "lineId": 1, "barcode": "2001234012508", "name": "Tomatoes", "type": "WEIGHTED",
            "weightKg": 1.250, "unitPrice": 7.90, "priceUnit": "PER_KG", "lineTotal": 9.88 },
  "cart": { "status": "OPEN", "subtotal": 9.88, "promotions": [], "totalDiscount": 0.00,
            "total": 9.88, "currency": "ILS" }
}
```

| Endpoint | Purpose |
|---|---|
| `POST /carts/{cartId}/items` + `Idempotency-Key` | Scan. Header `Idempotent-Replayed: true/false` says whether this is a replay |
| `GET /carts/{cartId}` | Lines + totals, with promotions recalculated using what is active now |
| `POST /internal/prices` | POS simulation: `{"branchId":1,"posUpdatedAt":"…","items":[{"barcode":"…","price":6.50}]}` |
| `GET /internal/branches/{branchId}/products/{barcode}` | The price as **this pod** serves it (shows cross-pod cache invalidation) |

Seed barcodes: Bamba `7290001000014`, Milk `7290001000021`, Cottage `7290001000038`, Cola `7290001000045`,
Hummus `7290001000052` (not sold in branch 2). Weight labels: tomatoes 1.250 kg `2001234012508`,
yellow cheese 0.350 kg `2004567003502`, cucumbers 0.800 kg `2001235008005`.

---

## Architecture

```
HTTP ─► CartController ─► ScanService (orchestration, no transaction)
                            │ 1. BarcodeParser            pure, no I/O
                            │ 2. fast replay              PK read of idempotency_record, no lock
                            │ 3. InFlightRequests         merge identical requests on this pod
                            │ 4. ScanBulkhead             cap scans in flight per pod → 503
                            │ 5. CartLocalGate            one DB connection per cart per pod
                            ▼
                          ScanTransaction (@Transactional, the only place that writes)
                            SELECT cart FOR UPDATE → idempotency check → status check
                            → CatalogService (Caffeine) → CartWriter (SQL upsert, version bump)
                            → PromotionEngine (pure Java) → INSERT idempotency_record
```

| Package | Responsibility |
|---|---|
| `barcode` | GS1 check digit, weighted-label decoding. Pure functions |
| `catalog` | Barcode → product + branch price, cache, `LISTEN/NOTIFY` invalidation, POS price endpoint |
| `promotion` | Engine (pure), strategies (one per promotion type), cached active promotions per branch |
| `cart` | Entities, SQL writes, read model / response shapes |
| `idempotency` | Stored responses, retention job |
| `scan` | The flow above |
| `common` | Money policy, error codes, RFC 7807 error handler |

### Data model

```mermaid
erDiagram
    branch   ||--o{ branch_price : "prices"
    product  ||--o{ branch_price : "priced in"
    category ||--o{ product : ""
    branch   ||--o{ cart : ""
    cart     ||--o{ cart_line : ""
    cart     ||--o{ idempotency_record : ""
    branch   |o--o{ promotion : "NULL = all branches"

    product      { bigint id PK  varchar barcode UK  varchar plu UK  varchar name  bigint category_id FK  varchar type }
    branch_price { bigint branch_id PK  bigint product_id PK  bigint price_agorot  timestamptz pos_updated_at  bigint version }
    cart         { uuid id PK  bigint branch_id FK  varchar status  bigint version }
    cart_line    { bigint id PK  uuid cart_id FK  bigint product_id  varchar barcode  varchar product_name  bigint category_id  varchar type  int quantity  int weight_grams  bigint unit_price_agorot  bigint line_total_agorot }
    promotion    { bigint id PK  varchar type  bigint branch_id  timestamptz valid_from  timestamptz valid_to  jsonb config }
    idempotency_record { uuid cart_id PK  uuid idem_key PK  varchar request_hash  text response_body }
```

Keys and indexes, and why each exists:

| Key / index | Why |
|---|---|
| `branch_price (branch_id, product_id)` PK | The hot lookup is one index probe, and a price row always belongs to a branch |
| `product.barcode`, `product.plu` UNIQUE | Lookup by scanned barcode or by PLU from a weight label |
| `cart_line (cart_id)` | Load a cart's lines |
| `ux_cart_line_unit (cart_id, product_id, unit_price_agorot) WHERE type='UNIT'` | One UNIT line per price; the target of the atomic `ON CONFLICT` upsert |
| `idempotency_record (cart_id, idem_key)` PK | The final guarantee that a scan is applied only once |
| `promotion (branch_id, valid_to)` | Load the promotions of a branch that have not ended |

Lines **snapshot** name, category and unit price. Later catalog or price changes never touch scanned lines.

---

## Key decisions and the alternatives considered

### 1. Concurrency: a pessimistic row lock per cart, in the database

Every scan runs `SELECT … FROM cart WHERE id = ? FOR UPDATE` with `SET LOCAL lock_timeout`.

* **The lock lives in the shared DB**, so it serializes scans of one cart no matter which pod receives them.
  An in-JVM `synchronized` lock cannot do that.
* **Contention is tiny.** Locks are per cart, and a cart belongs to one shopper, so two shoppers never wait for
  each other.
* **The cart status is read under the same lock.** A checkout that also locks the row cannot interleave with a scan,
  so a scan into a locked cart is always rejected.
* **Rejected: optimistic locking (`@Version` + retry).** With 20 concurrent scans of one cart, 19 would fail and retry
  in a loop. Waiting briefly on a row lock is cheaper and more predictable.
* **Rejected: a distributed lock (Redis, ZooKeeper).** The DB already serializes the writes. An external lock adds
  failure modes, such as the lease expiring while the transaction is still running.
* **Second layer:** UNIT lines are written with `INSERT … ON CONFLICT … DO UPDATE SET quantity = quantity + 1`. That is
  atomic even without the lock. The cart version is bumped with `UPDATE … SET version = version + 1 RETURNING version`.
* **Resource protection, not correctness:** `CartLocalGate` makes requests for the same cart on one pod wait in memory
  *before* borrowing a DB connection. Without it, N stuck requests would hold N pooled connections.
  The integration tests run one pod with the gate **disabled**, which proves correctness does not depend on it.

### 2. Idempotency

* The key is scoped **per cart**: PK `(cart_id, idem_key)`.
* After taking the cart lock, the transaction reads the idempotency record. When an original and a retry arrive
  together (even on different pods), the second waits on the lock and then sees the first's committed record, so it
  replays instead of applying again.
* The record is inserted **in the same transaction** as the line change. Either both commit or neither does.
* The response body is stored as `TEXT` and returned byte for byte. A replay is identical even if prices or
  promotions changed since. (`JSONB` would reorder keys.)
* The idempotency check runs **before** the status check, so a retry of a scan that succeeded just before checkout
  still gets its original success.
* Same key with a different barcode → `422 IDEMPOTENCY_KEY_REUSED` (detected by the stored SHA-256 of the request).
* Only successes are stored. Errors stay retryable.
* **Cheap retries:** a retry of a completed scan is answered from one PK read, with no lock. Identical requests in
  flight on the same pod are merged (`InFlightRequests`).
* **Final guard:** if any path ever skipped the lock, the PK rejects the duplicate insert. The whole transaction
  rolls back, and `ScanService` returns the stored winner. This is handled *outside* the transaction, because a
  Postgres transaction is unusable after an error.
* Records are deleted after 24h (`IdempotencyCleanupJob`).

### 3. Money and rounding

* Amounts are `long` agorot in Java and `BIGINT` in the DB: exact, fast integer math.
* `BigDecimal` is used only where fractions of an agora appear (weight × price per kg, percentages).
  Promotion config decimals are parsed with `USE_BIG_DECIMAL_FOR_FLOATS`, so `"percent": 12.5` never passes
  through a `double`.
* **Why not `float`/`double`:** binary floating point cannot represent 0.10 exactly (`0.1 + 0.2 != 0.3`). Errors
  accumulate across lines, and equality checks on money become unreliable.
* **Rounding mode: HALF_UP** to the agora. It is what shoppers and cashiers expect: 9.875 → 9.88.
  HALF_EVEN (banker's rounding) removes statistical bias across many transactions, but it is surprising on a single
  receipt (2.5 → 2). For a consumer receipt, HALF_UP is the more predictable choice.
* **Where rounding happens:** once per weighted line (the price printed on the label), and once per applied
  promotion (on the exact sum of its savings). Never per unit, and never again at cart level.
  Example: 10% on 3 × 0.95 = 0.285 → 0.29. Rounding per unit would give 0.30.

### 4. Promotion engine

Each type is a `PromotionStrategy` bean (`QUANTITY_FOR_PRICE`, `PERCENT_OFF_CATEGORY`) that answers one question:
*"for this product's units, which offers do you have: consume k units, save s?"* The engine core is type-agnostic.
**A new type is one new class plus rows in `promotion`; the engine does not change.** A test adds a
"second unit half price" type that way.

Algorithm (`PromotionEngine`):
1. Expand lines into units, group by product, and sort each group by price descending.
2. Collect every strategy's offers for each group.
3. Dynamic programming over the sorted units: `best[i] = max(best[i-1], best[i-k] + saving(offer, units[i-k..i)))`.
   Each unit is used by at most one offer, so promotions never stack.
4. Sum the exact savings per promotion, round once per promotion, and compute the totals.

**Optimality:** exact (the best possible result in every case) for any promotion whose savings depend only on
the units of a single product, which includes both required types.
* A bundle weights each unit it consumes by 1; a percentage weights it by p < 1.
* By the rearrangement inequality, an optimal assignment gives bundles the most expensive units, then percentages,
  then nothing.
* Such an assignment is a sequence of contiguous blocks of the sorted list, and the DP searches all of those.
* It also finds optima a greedy approach misses (tested: "3 for 10" vs "2 for 7" on 4 units).

Limits:
* The optimum is over exact amounts, so rounding can shift the result by at most half an agora per promotion.
* A future **cross-product** type (e.g. "buy X, get Y free") breaks the per-product split and would need an engine
  change (e.g. a global solver, or a greedy fallback that is not guaranteed optimal).

**Deterministic:** groups are ordered by product id, units by price, and offers by promotion id. Ties keep the
earlier option. A test shuffles lines and rules 100 times and expects the same result.

Validity windows are `[valid_from, valid_to)`, evaluated against "now" on every calculation. Misconfigured or
unknown promotions are logged and skipped: the shopper pays full price, but scanning still works.

### 5. Fast barcode → price lookup, and price updates across pods

* Each pod keeps a **Caffeine** cache: `(branch, barcode|PLU)` → product + price. A hit costs no DB round trip; a miss
  is one indexed query. Unknown barcodes are cached for 5s, so a storm of bad scans does not reach the DB.
* **Invalidation:** the price update calls `pg_notify('price_changed', …)` *inside* its transaction. Postgres
  delivers notifications **only on commit**, to every pod's `PriceChangeListener`, and each pod evicts the entry.
  There is no "DB updated but invalidation lost" problem, and a rollback sends nothing.
* **Missed notifications:** if the listener connection drops, the pod clears its whole cache on reconnect. A 60s TTL is
  a further backstop.
* **Rejected alternatives:**
  * Redis pub/sub: the DB update and the publish are two separate writes, so one can succeed without the other, and
    it adds a component.
  * TTL only: stale prices for the whole TTL.
  * No cache: the hottest query hits the DB on every scan.
* **Stale window:** a few milliseconds after a commit. This is acceptable because the response shows the price
  actually stored on the line, so "the shopper pays what they saw" still holds.
* Price updates per branch are serialized with `pg_advisory_xact_lock(branchId)`. A batch (a whole category, or a full
  price file) is one transaction: scans see all old or all new prices, never a mix. Scans never wait on it (MVCC).
* `pos_updated_at` guards against out-of-order POS messages (`409 STALE_PRICE_UPDATE`).

### 6. A price changes after a product was scanned

* The scanned line keeps its price.
* A later scan of the same UNIT product at the new price opens a **new line**. A UNIT line is unique per
  `(cart, product, price)`, so earlier units are never repriced.
* Quantity promotions still group the product's units across lines, so 2 at the old price + 1 at the new price still
  form one "3 for 12".

---

## Errors

One shape everywhere (RFC 7807, `application/problem+json`):
`{ "type", "title", "status", "detail", "code", "traceId" }`.

| HTTP | `code` | When |
|---|---|---|
| 400 | `MALFORMED_JSON` | Body missing or not JSON |
| 400 | `VALIDATION_ERROR` | `barcode` missing or blank, or other invalid fields |
| 400 | `MISSING_IDEMPOTENCY_KEY` / `INVALID_IDEMPOTENCY_KEY` | Header missing / not a UUID |
| 400 | `INVALID_CART_ID` | Path id not a UUID |
| 400 | `INVALID_BARCODE_FORMAT` | Not digits, or not 8/12/13/14 long |
| 400 | `INVALID_BARCODE_CHECKSUM` | Wrong GS1 check digit |
| 400 | `INVALID_WEIGHT` | Weight label with 0 g |
| 400 | `INVALID_PRICE` | Internal price update: ≤ 0 or more than 2 decimals |
| 404 | `CART_NOT_FOUND` / `PRODUCT_NOT_FOUND` / `BRANCH_NOT_FOUND` | Unknown id / barcode / PLU / branch |
| 404 | `PRODUCT_NOT_SOLD_IN_BRANCH` | Product exists, no price in this branch |
| 409 | `CART_NOT_OPEN` | Cart is `CHECKOUT_IN_PROGRESS` or `PAID` |
| 409 | `CART_BUSY` | Lock wait exceeded. `Retry-After`; retry with the **same** key |
| 409 | `STALE_PRICE_UPDATE` | Internal: older than the stored price |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Not `application/json` |
| 422 | `IDEMPOTENCY_KEY_REUSED` | Same key, different barcode |
| 422 | `PRODUCT_TYPE_MISMATCH` | Weighed product scanned by its plain barcode (no weight) |
| 503 | `SERVICE_OVERLOADED` | Pod bulkhead full or no DB connection. `Retry-After` |
| 503 | `REQUEST_TIMEOUT` | Transaction deadline exceeded, rolled back. `Retry-After` |
| 500 | `INTERNAL_ERROR` | Unexpected; details only in logs (by `traceId`) |

---

## Tests (`./mvnw test`, 90 tests)

* **Unit:**
  * `PromotionEngineTest`: conflicts in both directions, mixed optimum, a case where greedy fails, weighed items,
    per-promotion rounding, mixed prices, tie-break, shuffled input, unknown or broken config, plugging in a new type.
  * `BarcodeParserTest`: the spec example, wrong check digit, tampered weight, formats, zero weight.
  * `MoneyTest`: rounding policy.
* **Integration** (real PostgreSQL + **two app instances**, real HTTP):
  * 20 concurrent scans of one product, alternating between the pods → quantity 20, version 20, correct totals.
  * Concurrent weighted scans and concurrent scans of mixed products.
  * The same `Idempotency-Key` sent simultaneously to both pods → applied once and identical bodies. Repeated 10×.
  * Scans to a `CHECKOUT_IN_PROGRESS` / `PAID` cart → 409, including 10 concurrent attempts.
  * A price update through pod A reaches pod B's cache; old lines keep their price; stale updates are rejected.
  * End-to-end pricing, promotions per branch, response shape, and every error code.
* `HealthIntegrationTest`: liveness, readiness (with DB) and the price-listener health.
* Concurrency tests release all requests with a start latch and assert on database state. There are no sleeps.
* `scripts/smoke-test.ps1`: 46 end-to-end checks against a running app (one or two pods). Safe to re-run: it
  checks before/after deltas and restores the prices it changes.

---

## Assumptions

* Idempotency keys are unique per cart (UUIDs per scan); scope is `(cart, key)`.
* Weight labels use prefix `20` only (as specified). Other in-store prefixes (21–29) are treated as regular barcodes.
  A weighed product scanned by its plain barcode is rejected, because there is no weight.
* Accepted barcode lengths are 8/12/13/14 digits with a GS1 check digit.
* Only `QUANTITY_FOR_PRICE` for unit products; weighed items never join quantity bundles.
* `GET /carts/{id}` recalculates promotions with what is active *now*. A scan response reflects the moment of the
  scan. A promotion that ends between scans drops out at the next calculation.
* A price change does not reprice already-scanned units, including price drops. Whether to give the lower price is a
  business decision.
* `posUpdatedAt` is optional in the internal endpoint (defaults to server time).
* Inventory is not decremented at scan time. In Scan & Go the item is already in the basket, and a per-product stock
  row updated on every scan would be a write hotspot. Stock belongs to checkout / POS reporting.

## Out of scope

Opening carts, checkout/payment, POS reporting, authentication (the `/internal/*` endpoints would sit behind
service-to-service auth), and a promotion admin API. Promotions are seeded; their cache uses a 30s TTL.

## Before production (hundreds of branches)

* **Database:** PgBouncer in front; size the pools (small per pod). Partition `idempotency_record` by day and drop
  old partitions instead of `DELETE`. Shard by `branch_id` if one primary is not enough (carts never cross branches,
  so it is a natural shard key).
* **Price feed:** consume POS updates from a queue (idempotent by `pos_updated_at`), not HTTP. A full-catalog import
  per branch already uses a single "whole branch" invalidation.
* **Promotions:** an admin API that issues `NOTIFY promotions_changed` like prices do; consider freezing applied
  promotions at checkout.
* **Checkout:** must take the same `FOR UPDATE` lock when it moves a cart to `CHECKOUT_IN_PROGRESS`. Use an outbox
  table for events to POS and payment.
* **Observability:** expose actuator on an internal port; metrics for scan latency, lock wait, `CART_BUSY` rate, cache hit ratio, listener reconnects,
  and bulkhead rejections. Use `traceId` in logs and propagate it to clients.
* **Security:** authentication, and binding a cart to a shopper and device. Rate limiting per cart and per device.
* **Clients:** retry with the same key, exponential backoff with jitter, and a client timeout of at least the server
  deadline (~3s). Use `cartVersion` to ignore out-of-order responses on multiple devices.
* Java 21 with virtual threads (the dev environment here was Java 17).
