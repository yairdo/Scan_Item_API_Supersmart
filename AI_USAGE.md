# AI usage

## Tools and how they were used

**Claude Code (Claude Opus 5.5)** in the Claude desktop app was used for the whole task: design, implementation,
tests and documentation. The full session is in [`ai-session/transcript.md`](ai-session/transcript.md).

How I worked with it:

1. **Design before code.** I asked for a design plan in pseudo code, with the reasoning for every step, before any
   code was written. The focus areas were fast responses, large scale, and concurrent requests / race conditions.
2. **Challenging the plan** with my own questions before approving it (details below).
3. **A requirements re-check:** I made the tool re-read the task file against the plan before implementing.
4. **Implementation**, with the tool running the tests and the app itself, committing in small steps.
5. **Verification against the task:** I went through the task's requirements one by one (24 questions), then
   tested the running app by hand.

## Where I corrected, rejected or redirected the tool

### 1. Rejected: "run it with Docker, or a special Maven goal"
* **The tool's proposal:** the task allows `./mvnw spring-boot:run` *or* `docker compose up`. The tool's first version
  needed a running PostgreSQL for `spring-boot:run`. As the no-Docker alternative it offered
  `./mvnw spring-boot:test-run -Dspring-boot.run.main-class=…LocalDevApplication`.
* **Why I rejected it:** reviewers should be able to run the project with the one plain command, without installing
  PostgreSQL or Docker.
* **Result:** `./mvnw spring-boot:run` now starts an embedded PostgreSQL when no `DB_URL` is set. The library is
  excluded from the packaged jar, so Docker and production still require a real database.

### 2. The design questions that changed the plan
* **Same shopper on several devices** → the response carries `cartVersion`, so the app can ignore stale responses.
* **Retries over weak WiFi piling up behind each other** → the plan only had the DB lock. Added:
  * a fast replay check *before* the lock;
  * merging of identical in-flight requests on a pod;
  * a per-cart gate before taking a DB connection;
  * a per-pod bulkhead;
  * hard timeouts.
* **Branch and category level locking** → I asked whether branches need their own lock. The answer became: no
  branch lock for scans (it would serialize a whole store). A per-branch advisory lock only for price imports, and
  a `pos_updated_at` guard against out-of-order POS updates.
* **A price change after a product was scanned** → the first rule, "repeat scan increments the line", would have
  repriced units already scanned. Lines are now unique per `(cart, product, price)`, and quantity promotions still
  group units of the same product across prices.
* **A full error map** → every error got a stable code and HTTP status, listed in the README.

### 3. The requirements re-check found a test that could not fail
* **What the re-check found:**
  * The plan had no Maven wrapper.
  * More important: the planned "20 concurrent scans" test ran against one app instance, where the in-pod per-cart
    gate would serialize the requests in memory. The test would pass even with no database lock, and prove nothing
    about multiple pods.
* **Result:** the integration tests start **two** app instances on one database. One has the in-pod gate disabled,
  and requests alternate between them.

### 4. Verification found gaps
* **What my 24-point check surfaced:**
  * The service was Kubernetes-ready in design, but had no health probes.
  * Manual testing needed long, error-prone commands.
* **Result:**
  * Actuator liveness/readiness probes. Readiness includes the DB; liveness deliberately does not.
  * Graceful shutdown.
  * `scripts/smoke-test.ps1` (46 end-to-end checks).

## Bugs caught by the tests and the tool during implementation

* **Lost cart-version updates.** The first implementation bumped `@Version` through JPA dirty-checking
  (`cart.updatedAt = now`). The 20-concurrent-scans test failed with version 18 instead of 20: when two scans read
  the same clock value the entity was not dirty, so the increment silently did not happen. Fixed with an explicit
  `UPDATE cart SET version = version + 1 … RETURNING version` under the row lock.
* **The wrong application started.** A Maven plugin setting for the dev runner made `spring-boot:run` start it too.
  Caught by checking which class actually started.
* **Catching a unique-key violation inside the transaction** (rejected pattern). In PostgreSQL the transaction is
  aborted after the error. The violation now rolls the whole transaction back, and the stored result is read
  outside it.
* **Smaller details:**
  * The stored response is `TEXT`, not `JSONB` (JSONB reorders keys, so a replay would not be byte-identical).
  * Promotion config is parsed with `USE_BIG_DECIMAL_FOR_FLOATS`, so `12.5` never becomes a `double`.
  * The idempotency record always does a plain INSERT (`Persistable.isNew()`) rather than `merge`.
* **No Docker on the dev machine:** Testcontainers could not run there. The tests use embedded PostgreSQL binaries,
  which is still a real database.
