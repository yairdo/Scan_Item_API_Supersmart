package com.supersmart.scanitem.scan;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.config.AppProperties;
import org.springframework.stereotype.Component;

/**
 * In-pod, per-cart gate taken BEFORE borrowing a DB connection.
 *
 * <p>This is a resource optimization, NOT the correctness mechanism (that is the DB row lock, which works across
 * pods). Without it, N concurrent requests for one cart on one pod would hold N pooled connections while they wait
 * on the same row lock. With it, they wait in memory and at most one connection per cart per pod is in use.
 *
 * <p>Striped (fixed array of locks) so memory is bounded no matter how many carts exist. Two carts may share a
 * stripe; that only adds a few ms of waiting, never incorrect results. Fair locks keep scans of a cart in FIFO
 * order. The integration tests run one pod with the gate disabled to prove correctness without it.
 */
@Component
public class CartLocalGate {

    private static final int STRIPES = 1024;

    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];
    private final boolean enabled;
    private final long waitMs;

    public CartLocalGate(AppProperties properties) {
        this.enabled = properties.scan().localGateEnabled();
        this.waitMs = properties.scan().localGateWaitMs();
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new ReentrantLock(true);
        }
    }

    public <T> T call(UUID cartId, Supplier<T> work) {
        if (!enabled) {
            return work.get();
        }
        ReentrantLock lock = locks[Math.floorMod(cartId.hashCode(), STRIPES)];
        try {
            if (!lock.tryLock(waitMs, TimeUnit.MILLISECONDS)) {
                throw new ApiException(ErrorCode.CART_BUSY, "Too many concurrent scans of cart " + cartId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.REQUEST_TIMEOUT, "Interrupted while waiting for cart " + cartId);
        }
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }
}
