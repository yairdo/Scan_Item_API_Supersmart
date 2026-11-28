package com.supersmart.scanitem.promotion;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.stereotype.Component;

/**
 * "3 Bamba for 12 ILS". Config: {@code {"productId": 1, "quantity": 3, "priceAgorot": 1200}}.
 * Each application consumes {@code quantity} units of the product; weighed items never take part.
 */
@Component
public class QuantityForPriceStrategy implements PromotionStrategy {

    public static final String TYPE = "QUANTITY_FOR_PRICE";
    private static final BigDecimal NOT_APPLICABLE = BigDecimal.ZERO;

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public List<Offer> offers(PromotionRule rule, ProductGroup group) {
        long productId = rule.requireLong("productId");
        long quantity = rule.requireLong("quantity");
        long bundlePrice = rule.requireLong("priceAgorot");
        if (quantity < 1 || quantity > 1000 || bundlePrice < 0) {
            throw new IllegalArgumentException("Promotion " + rule.id() + ": invalid quantity/price");
        }
        if (group.productId() != productId) {
            return List.of();
        }
        return List.of(new Offer(rule.id(), (int) quantity, units -> {
            long regular = 0;
            for (PricedUnit unit : units) {
                if (unit.weighted()) {
                    return NOT_APPLICABLE;
                }
                regular += unit.priceAgorot();
            }
            return BigDecimal.valueOf(regular - bundlePrice); // <= 0 when the "deal" is not cheaper
        }));
    }
}
