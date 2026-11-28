package com.supersmart.scanitem.promotion;

import java.util.List;

/**
 * Extension point: one implementation per promotion type. Adding a type = adding a Spring bean that implements
 * this interface (plus rows in the promotion table). The engine core does not change.
 */
public interface PromotionStrategy {

    /** Value of the {@code promotion.type} column this strategy handles. */
    String type();

    /**
     * The ways {@code rule} can be applied to one product group. Return an empty list when it does not apply.
     * May throw {@link IllegalArgumentException} for an invalid config; the engine then skips the rule.
     */
    List<Offer> offers(PromotionRule rule, ProductGroup group);
}
