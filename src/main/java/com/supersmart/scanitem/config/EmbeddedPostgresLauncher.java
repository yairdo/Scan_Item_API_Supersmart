package com.supersmart.scanitem.config;

import java.io.IOException;
import java.util.Map;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

/**
 * Only loaded when the embedded PostgreSQL library is on the classpath (checked by
 * {@link EmbeddedDatabaseEnvironmentPostProcessor} before touching this class).
 */
final class EmbeddedPostgresLauncher {

    private static EmbeddedPostgres instance;

    private EmbeddedPostgresLauncher() {
    }

    /** One database per JVM, stopped on JVM exit. */
    static synchronized Map<String, Object> start() {
        if (instance == null) {
            try {
                instance = EmbeddedPostgres.builder().start();
            } catch (IOException e) {
                throw new IllegalStateException("Could not start embedded PostgreSQL; set DB_URL to use your own database", e);
            }
            EmbeddedPostgres started = instance;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    started.close();
                } catch (IOException ignored) {
                    // shutting down
                }
            }, "embedded-postgres-shutdown"));
        }
        return Map.of(
                "spring.datasource.url", instance.getJdbcUrl("postgres", "postgres"),
                "spring.datasource.username", "postgres",
                "spring.datasource.password", "postgres");
    }
}
