package com.supersmart.scanitem.catalog;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import com.supersmart.scanitem.config.AppProperties;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Keeps the catalog cache of THIS pod in sync with price changes made by ANY pod.
 *
 * <p>Price updates call {@code pg_notify('price_changed', ...)} inside their transaction. Postgres delivers the
 * notification to every listener only when that transaction commits, so a pod never evicts too early and an
 * update that rolls back sends nothing. That avoids the "DB updated but invalidation message lost" problem a
 * separate broker would have.
 *
 * <p>Uses one dedicated connection (not from the Hikari pool). If it drops, notifications may be missed, so the
 * whole cache is cleared on reconnect.
 */
@Component
public class PriceChangeListener implements SmartLifecycle {

    public static final String CHANNEL = "price_changed";
    private static final Logger log = LoggerFactory.getLogger(PriceChangeListener.class);

    private final CatalogService catalog;
    private final DataSourceProperties dataSource;
    private final boolean enabled;
    private volatile boolean running;
    private volatile boolean listening;
    private Thread worker;

    public PriceChangeListener(CatalogService catalog, DataSourceProperties dataSource, AppProperties properties) {
        this.catalog = catalog;
        this.dataSource = dataSource;
        this.enabled = properties.catalog().listenerEnabled();
    }

    /** Payload: "branchId:barcode:plu" for one product, or "branchId:*" for the whole branch. */
    public static String payload(long branchId, String barcode, String plu) {
        return branchId + ":" + barcode + ":" + (plu == null ? "" : plu);
    }

    public static String branchPayload(long branchId) {
        return branchId + ":*";
    }

    public boolean isListening() {
        return listening;
    }

    @Override
    public void start() {
        if (!enabled) {
            return;
        }
        running = true;
        worker = new Thread(this::run, "price-change-listener");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public void stop() {
        running = false;
        if (worker != null) {
            worker.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void run() {
        while (running) {
            try (Connection connection = DriverManager.getConnection(
                    dataSource.determineUrl(), dataSource.determineUsername(), dataSource.determinePassword())) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("LISTEN " + CHANNEL);
                }
                catalog.evictAll(); // anything cached before we were listening may be stale
                listening = true;
                log.info("Listening for price changes");
                PGConnection pg = connection.unwrap(PGConnection.class);
                while (running) {
                    PGNotification[] notifications = pg.getNotifications(1000);
                    if (notifications != null) {
                        for (PGNotification notification : notifications) {
                            handle(notification.getParameter());
                        }
                    }
                }
            } catch (SQLException e) {
                listening = false;
                if (running) {
                    log.warn("Price listener connection lost, clearing cache and reconnecting: {}", e.getMessage());
                    catalog.evictAll();
                    pause();
                }
            }
        }
        listening = false;
    }

    void handle(String payload) {
        String[] parts = payload.split(":", -1);
        try {
            long branchId = Long.parseLong(parts[0]);
            if (parts.length == 2 && "*".equals(parts[1])) {
                catalog.evictBranch(branchId);
            } else if (parts.length == 3) {
                catalog.evict(branchId, parts[1], parts[2]);
            } else {
                catalog.evictAll();
            }
        } catch (NumberFormatException e) {
            catalog.evictAll(); // unknown format: be safe
        }
    }

    private void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
