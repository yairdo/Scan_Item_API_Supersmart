package com.supersmart.scanitem.promotion;

/**
 * One cart line as input to the engine.
 * For a UNIT line: {@code quantity} units of {@code unitAmountAgorot} each (the price snapshotted at scan time).
 * For a WEIGHTED line: quantity 1 and {@code unitAmountAgorot} = the line total (a weighed bag is indivisible).
 */
public record PricingItem(long productId, long categoryId, boolean weighted, int quantity, long unitAmountAgorot) {

    public long totalAgorot() {
        return unitAmountAgorot * quantity;
    }
}
