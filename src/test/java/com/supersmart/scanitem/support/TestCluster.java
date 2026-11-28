package com.supersmart.scanitem.support;

import java.io.IOException;
import java.io.UncheckedIOException;

import javax.sql.DataSource;

import com.supersmart.scanitem.ScanItemApplication;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * One real PostgreSQL (embedded binaries, no Docker needed) and TWO instances of the application on random ports,
 * both pointing at it - the same topology as several pods in Kubernetes. Started once per test JVM.
 *
 * <ul>
 *   <li>pod A: production settings (in-pod per-cart gate enabled).</li>
 *   <li>pod B: in-pod gate DISABLED, so correctness rests on the database alone (row lock + idempotency PK).</li>
 * </ul>
 */
public final class TestCluster {

    public record Pod(String name, ConfigurableApplicationContext context, String baseUrl) {
    }

    private static TestCluster instance;

    public final EmbeddedPostgres postgres;
    public final JdbcTemplate jdbc;
    public final Pod podA;
    public final Pod podB;

    private TestCluster() {
        try {
            postgres = EmbeddedPostgres.builder().start();
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot start embedded PostgreSQL", e);
        }
        DataSource dataSource = postgres.getPostgresDatabase();
        jdbc = new JdbcTemplate(dataSource);
        String url = postgres.getJdbcUrl("postgres", "postgres");
        podA = startPod("pod-a", url, true);
        podB = startPod("pod-b", url, false);
        Runtime.getRuntime().addShutdownHook(new Thread(this::close));
    }

    public static synchronized TestCluster get() {
        if (instance == null) {
            instance = new TestCluster();
        }
        return instance;
    }

    private static Pod startPod(String name, String jdbcUrl, boolean localGate) {
        ConfigurableApplicationContext context = new SpringApplicationBuilder(ScanItemApplication.class)
                .run(
                        "--server.port=0",
                        "--spring.datasource.url=" + jdbcUrl,
                        "--spring.datasource.username=postgres",
                        "--spring.datasource.password=postgres",
                        "--spring.main.banner-mode=off",
                        "--app.scan.local-gate-enabled=" + localGate,
                        // generous deadlines: tests assert correctness, not latency, on a cold JVM
                        "--app.scan.lock-timeout-ms=10000",
                        "--app.scan.tx-timeout-seconds=20",
                        "--app.scan.local-gate-wait-ms=20000",
                        "--spring.datasource.hikari.connection-timeout=10000");
        String port = context.getEnvironment().getProperty("local.server.port");
        return new Pod(name, context, "http://localhost:" + port);
    }

    private void close() {
        podA.context().close();
        podB.context().close();
        try {
            postgres.close();
        } catch (IOException ignored) {
            // shutting down
        }
    }
}
