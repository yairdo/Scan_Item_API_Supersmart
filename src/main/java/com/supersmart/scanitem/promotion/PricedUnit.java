package com.supersmart.scanitem.promotion;

/** A single sellable unit (one item, or one weighed bag) - the smallest thing a promotion can consume. */
public record PricedUnit(long productId, long categoryId, boolean weighted, long priceAgorot) {
}
