package com.supersmart.scanitem.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(Scan scan, Catalog catalog, Promotions promotions, Idempotency idempotency) {

    public record Scan(long lockTimeoutMs,
                       int txTimeoutSeconds,
                       boolean localGateEnabled,
                       long localGateWaitMs,
                       int maxConcurrent,
                       long overloadWaitMs) {
    }

    public record Catalog(long maxSize,
                          long ttlSeconds,
                          long negativeTtlSeconds,
                          boolean listenerEnabled,
                          int bulkNotifyThreshold) {
    }

    public record Promotions(long cacheTtlSeconds) {
    }

    public record Idempotency(long retentionHours) {
    }
}
