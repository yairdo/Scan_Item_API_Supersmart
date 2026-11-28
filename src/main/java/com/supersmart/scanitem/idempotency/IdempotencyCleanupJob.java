package com.supersmart.scanitem.idempotency;

import java.time.Clock;
import java.time.Duration;

import com.supersmart.scanitem.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Retries only happen within seconds or minutes of a scan, so records are kept for a bounded time (default 24h).
 * Safe to run on every pod at once: the delete is idempotent. In production, partition the table by day and drop
 * old partitions instead.
 */
@Component
public class IdempotencyCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyCleanupJob.class);

    private final IdempotencyRepository repository;
    private final Clock clock;
    private final Duration retention;

    public IdempotencyCleanupJob(IdempotencyRepository repository, Clock clock, AppProperties properties) {
        this.repository = repository;
        this.clock = clock;
        this.retention = Duration.ofHours(properties.idempotency().retentionHours());
    }

    @Scheduled(fixedDelayString = "${app.idempotency.cleanup-interval-ms}",
            initialDelayString = "${app.idempotency.cleanup-interval-ms}")
    public void purgeExpired() {
        int deleted = repository.deleteCreatedBefore(clock.instant().minus(retention));
        if (deleted > 0) {
            log.info("Deleted {} expired idempotency records", deleted);
        }
    }
}
