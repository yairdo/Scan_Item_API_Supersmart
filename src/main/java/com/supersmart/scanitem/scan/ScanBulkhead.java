package com.supersmart.scanitem.scan;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.config.AppProperties;
import org.springframework.stereotype.Component;

/**
 * Caps scans in flight per pod. When the pod is saturated a scan fails fast with 503 + Retry-After instead of
 * joining an ever-growing queue (which only produces timeouts and more client retries).
 */
@Component
public class ScanBulkhead {

    private final Semaphore permits;
    private final long waitMs;

    public ScanBulkhead(AppProperties properties) {
        this.permits = new Semaphore(properties.scan().maxConcurrent());
        this.waitMs = properties.scan().overloadWaitMs();
    }

    public <T> T call(Supplier<T> work) {
        try {
            if (!permits.tryAcquire(waitMs, TimeUnit.MILLISECONDS)) {
                throw new ApiException(ErrorCode.SERVICE_OVERLOADED, "Too many scans in progress on this instance");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ErrorCode.REQUEST_TIMEOUT, "Interrupted while waiting for capacity");
        }
        try {
            return work.get();
        } finally {
            permits.release();
        }
    }
}
