package com.supersmart.scanitem.scan;

/**
 * @param body     the exact JSON body (stored for replays)
 * @param replayed true when this response is a replay of an earlier request with the same Idempotency-Key
 */
public record ScanOutcome(String body, boolean replayed) {

    public static ScanOutcome fresh(String body) {
        return new ScanOutcome(body, false);
    }

    public static ScanOutcome replay(String body) {
        return new ScanOutcome(body, true);
    }

    public ScanOutcome asReplay() {
        return replay(body);
    }
}
