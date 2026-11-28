# AI usage

## Tools and how they were used

**Claude Code (Claude Opus 5.5)** in the Claude desktop app was used for the whole task. The session transcript is
in [`ai-session/`](ai-session/).

1. **Design before code.** I asked for a design plan in pseudo code, with the reasoning for every step, before any
   code was written. The focus areas were fast responses, large scale, and concurrent requests / race conditions.
2. **Challenging the plan.** I pushed back with seven questions, and each one changed the design:
   * the same user on several devices → `cartVersion` in the response;
   * retries over weak WiFi piling up → fast replay before the lock, in-pod merging of duplicate requests,
     a per-cart in-pod gate, a bulkhead, and hard timeouts;
   * locking per branch and per category → no branch lock for scans; an advisory lock per branch only for price
     imports; a `pos_updated_at` guard;
   * duplicate keys vs. new scans of the same product;
   * write bottlenecks on the shared DB;
   * a price change after a product was scanned → a new line per price, and promotions grouped by product across
     prices;
   * a full map of errors to codes.
3. **Requirements re-check.** Before implementation I asked the tool to re-read the task file against the plan.
   It found two gaps: the Maven wrapper was missing, and the planned concurrency test would not actually prove the
   DB lock.
4. **Implementation, tests and documentation** were generated with the tool, then reviewed, run (the full suite
   4 times in a row, plus a smoke test against the running app) and committed in steps.

## Suggestions that were corrected or rejected

### 1. Cart version bump via JPA dirty-checking (a bug the tests caught)
* **First version:** the scan set `cart.updatedAt = now` so that Hibernate would increment `@Version` on flush.
* **What went wrong:** the 20-concurrent-scans test failed with version **18**, not 20. When two scans read the same
  clock value, the entity was not dirty, so no version increment happened, silently.
* **Fix:** an explicit, atomic `UPDATE cart SET version = version + 1 … RETURNING version` under the row lock.
* **Lesson:** never derive a counter from "did a timestamp change".

### 2. A concurrency test that could not fail
* **The plan:** run the 20 concurrent scans against one app instance.
* **The problem:** the in-pod per-cart gate would serialize them in memory, so the test would pass even with no DB
  lock at all, and prove nothing about multiple pods.
* **Fix:** the tests run **two** app instances on one DB. One has the gate disabled, and requests alternate between
  them.

### 3. Catching the unique-key violation inside the transaction (rejected)
* **The usual pattern:** `try { insert } catch (DataIntegrityViolationException) { read existing }` inside
  `@Transactional`.
* **Why it fails:** in PostgreSQL the transaction is aborted after the error, so the follow-up read fails, and the
  partial cart change would be committed or lost depending on the code path.
* **Fix:** the violation propagates, the whole transaction rolls back, and the stored winner is read in
  `ScanService`, *outside* the transaction.

### 4. Smaller corrections
* **Stored response type:** `JSONB` for the stored response was replaced by `TEXT`. `JSONB` normalizes key order and
  whitespace, so a replay would not be byte-identical.
* **Promotion config parsing:** Jackson's default turned `"percent": 12.5` into a `double`. Switched to
  `USE_BIG_DECIMAL_FOR_FLOATS`.
* **Saving the idempotency record:** `repository.save()` with an assigned composite id does a `merge`
  (SELECT then INSERT). Changed to `Persistable.isNew()`, so it is always a plain INSERT that hits the PK.
* **Repeat scan after a price change:** "increment the UNIT line" would have repriced units the shopper had already
  scanned. Lines are now unique per `(cart, product, price)`.
* **No Docker on the dev machine:** Testcontainers could not run there. Switched the tests to embedded PostgreSQL
  binaries (still a real database). `./mvnw spring-boot:run` starts the same embedded database when no `DB_URL`
  is set, and the library is excluded from the packaged jar so it can never activate in Docker or production.
