package com.supersmart.scanitem.promotion;

import java.util.List;

/**
 * All units of one product in the cart, sorted by price descending (deterministic, scan-order independent).
 * Units of the same product can have different prices when the price changed between scans.
 */
public record ProductGroup(long productId, long categoryId, List<PricedUnit> units) {
}
