package com.supersmart.scanitem.promotion;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * "10% off dairy". Config: {@code {"categoryId": 2, "percent": 10}}. Applies per unit, including weighed items.
 * The saving is kept exact here; it is rounded once per promotion by the engine.
 */
@Component
public class PercentOffCategoryStrategy implements PromotionStrategy {

    public static final String TYPE = "PERCENT_OFF_CATEGORY";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public List<Offer> offers(PromotionRule rule, ProductGroup group) {
        long categoryId = rule.requireLong("categoryId");
        BigDecimal percent = rule.requireDecimal("percent");
        if (percent.signum() <= 0 || percent.compareTo(HUNDRED) > 0) {
            throw new IllegalArgumentException("Promotion " + rule.id() + ": percent must be in (0, 100]");
        }
        if (group.categoryId() != categoryId) {
            return List.of();
        }
        return List.of(new Offer(rule.id(), 1,
                units -> BigDecimal.valueOf(units.get(0).priceAgorot()).multiply(percent).movePointLeft(2)));
    }
}
