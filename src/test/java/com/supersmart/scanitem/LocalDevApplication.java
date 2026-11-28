package com.supersmart.scanitem;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.SpringApplication;

/**
 * Runs the service against an embedded PostgreSQL, for machines without Docker:
 * {@code ./mvnw spring-boot:test-run -Dspring-boot.run.main-class=com.supersmart.scanitem.LocalDevApplication}. Data is lost on exit.
 */
public class LocalDevApplication {

    public static void main(String[] args) throws Exception {
        EmbeddedPostgres postgres = EmbeddedPostgres.builder().start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                postgres.close();
            } catch (Exception ignored) {
                // shutting down
            }
        }));
        System.setProperty("spring.datasource.url", postgres.getJdbcUrl("postgres", "postgres"));
        System.setProperty("spring.datasource.username", "postgres");
        System.setProperty("spring.datasource.password", "postgres");
        SpringApplication.run(ScanItemApplication.class, args);
    }
}
