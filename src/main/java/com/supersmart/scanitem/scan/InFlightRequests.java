package com.supersmart.scanitem.scan;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.config.AppProperties;
import org.springframework.stereotype.Component;

/**
 * Merges duplicate requests (same cart + Idempotency-Key) that are in flight on THIS pod at the same moment: the
 * first one does the work, the others wait for its result instead of taking another DB connection.
 * Duplicates arriving on other pods are handled by the DB (row lock + idempotency record).
 */
@Component
public class InFlightRequests {

    record Key(UUID cartId, UUID idemKey) {
    }

    private record Entry(String requestHash, CompletableFuture<ScanOutcome> result) {
    }

    private final ConcurrentMap<Key, Entry> inFlight = new ConcurrentHashMap<>();
    private final long waitMs;

    public InFlightRequests(AppProperties properties) {
        // a waiter never needs longer than the leader's gate wait + transaction deadline
        this.waitMs = properties.scan().localGateWaitMs() + properties.scan().txTimeoutSeconds() * 1000L;
    }

    public ScanOutcome runOnce(UUID cartId, UUID idemKey, String requestHash, Supplier<ScanOutcome> work) {
        Key key = new Key(cartId, idemKey);
        Entry mine = new Entry(requestHash, new CompletableFuture<>());
        Entry leader = inFlight.putIfAbsent(key, mine);
        if (leader != null) {
            return awaitLeader(leader, requestHash);
        }
        try {
            ScanOutcome outcome = work.get();
            mine.result().complete(outcome);
            return outcome;
        } catch (RuntimeException e) {
            mine.result().completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    private ScanOutcome awaitLeader(Entry leader, String requestHash) {
        if (!leader.requestHash().equals(requestHash)) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "Idempotency-Key is already in use by a different request on this cart");
        }
        try {
            return leader.result().get(waitMs, TimeUnit.MILLISECONDS).asReplay();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime; // same error as the original request (errors are not stored, so they stay retryable)
            }
            throw new IllegalStateException(e.getCause());
        } catch (TimeoutException e) {
            throw new ApiException(ErrorCode.CART_BUSY, "Original request is still in progress");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.REQUEST_TIMEOUT, "Interrupted while waiting for the original request");
        }
    }
}
