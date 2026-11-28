package com.supersmart.scanitem.config;

import java.util.Map;

import org.apache.commons.logging.Log;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigDataEnvironmentPostProcessor;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.boot.logging.DeferredLogFactory;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.ClassUtils;
import org.springframework.util.StringUtils;

/**
 * Zero-setup local run: when no database URL is configured ({@code DB_URL} unset) and the embedded PostgreSQL
 * library is on the classpath, start a real PostgreSQL in-process and point the datasource at it.
 *
 * <p>That makes {@code ./mvnw spring-boot:run} work on a machine with neither PostgreSQL nor Docker. The library
 * is excluded from the packaged jar (see pom.xml), so in Docker / production this never activates. There a missing
 * {@code DB_URL} fails at startup, as it should.
 */
public class EmbeddedDatabaseEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    private static final String EMBEDDED_POSTGRES_CLASS = "io.zonky.test.db.postgres.embedded.EmbeddedPostgres";

    private final Log log;

    public EmbeddedDatabaseEnvironmentPostProcessor(DeferredLogFactory logFactory) {
        this.log = logFactory.getLog(EmbeddedDatabaseEnvironmentPostProcessor.class);
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (StringUtils.hasText(environment.getProperty("spring.datasource.url"))) {
            return; // a real database was configured
        }
        if (!environment.getProperty("app.embedded-db.enabled", Boolean.class, true)) {
            return;
        }
        if (!ClassUtils.isPresent(EMBEDDED_POSTGRES_CLASS, getClass().getClassLoader())) {
            return; // packaged jar: no embedded database, DB_URL is required
        }
        Map<String, Object> datasource = EmbeddedPostgresLauncher.start();
        environment.getPropertySources().addFirst(new MapPropertySource("embeddedPostgres", datasource));
        log.warn("No DB_URL configured: started an EMBEDDED PostgreSQL for local development at "
                + datasource.get("spring.datasource.url") + " (data is discarded on exit)");
    }

    /** After application.yml has been loaded, so DB_URL / spring.datasource.url can be inspected. */
    @Override
    public int getOrder() {
        return ConfigDataEnvironmentPostProcessor.ORDER + 1;
    }
}
