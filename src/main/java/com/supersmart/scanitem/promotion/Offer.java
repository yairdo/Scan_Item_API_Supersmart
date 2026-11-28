package com.supersmart.scanitem.promotion;

import java.math.BigDecimal;
import java.util.List;
import java.util.function.Function;

/**
 * One way a promotion can be applied once: it consumes {@code size} units and saves
 * {@code savings.apply(units)} agorot (exact, unrounded). A non-positive saving means "not applicable".
 */
public record Offer(long promotionId, int size, Function<List<PricedUnit>, BigDecimal> savings) {

    public Offer {
        if (size <= 0) {
            throw new IllegalArgumentException("Offer size must be positive");
        }
    }
}
