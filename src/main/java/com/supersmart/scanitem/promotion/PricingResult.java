package com.supersmart.scanitem.promotion;

import java.util.List;

public record PricingResult(long subtotalAgorot, List<AppliedPromotion> promotions, long totalDiscountAgorot,
                            long totalAgorot) {
}
