package com.supersmart.scanitem.catalog;

import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

/**
 * Shows in {@code /actuator/health} as "priceListener". Deliberately NOT part of the liveness or readiness group:
 * without the listener the pod still serves correct scans, and prices are refreshed by the cache TTL.
 * It is a signal to alert on, not a reason to restart the pod or stop sending it traffic.
 */
@Component
public class PriceListenerHealthIndicator implements HealthIndicator {

    private final PriceChangeListener listener;

    public PriceListenerHealthIndicator(PriceChangeListener listener) {
        this.listener = listener;
    }

    @Override
    public Health health() {
        return listener.isListening()
                ? Health.up().withDetail("channel", PriceChangeListener.CHANNEL).build()
                : Health.down().withDetail("reason", "not listening for price changes; cache relies on TTL").build();
    }
}
