package com.supersmart.scanitem.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Money policy for the whole service.
 * <ul>
 *   <li>Amounts are stored, summed and compared as {@code long} agorot (1/100 ILS). Integer math is exact.</li>
 *   <li>{@link BigDecimal} is used only for intermediate math that can produce fractions of an agora
 *       (weight x price per kg, percentage discounts). Never {@code float}/{@code double}: binary floating point
 *       cannot represent 0.1 exactly and errors accumulate across lines.</li>
 *   <li>Rounding: {@link RoundingMode#HALF_UP} to a whole agora, applied once per weighted line and once per
 *       applied promotion (never per unit, never again at cart level).</li>
 * </ul>
 */
public final class Money {

    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;
    private static final BigDecimal GRAMS_PER_KG = BigDecimal.valueOf(1000);

    private Money() {
    }

    /** Rounds an exact, possibly fractional, amount of agorot to a whole agora. */
    public static long roundToAgora(BigDecimal exactAgorot) {
        return exactAgorot.setScale(0, ROUNDING).longValueExact();
    }

    /** Price of a weighed item: price per kg x weight, rounded to the agora. */
    public static long weightedPrice(long pricePerKgAgorot, int grams) {
        BigDecimal exact = BigDecimal.valueOf(pricePerKgAgorot)
                .multiply(BigDecimal.valueOf(grams))
                .divide(GRAMS_PER_KG); // dividing by a power of ten is always exact
        return roundToAgora(exact);
    }

    /** For API output: 590 -> 5.90 (scale 2 is preserved in JSON). */
    public static BigDecimal toShekels(long agorot) {
        return BigDecimal.valueOf(agorot, 2);
    }

    /** For API input: 5.9 -> 590. Rejects more than two decimal places instead of silently rounding. */
    public static long fromShekels(BigDecimal shekels) {
        return shekels.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY).longValueExact();
    }
}
