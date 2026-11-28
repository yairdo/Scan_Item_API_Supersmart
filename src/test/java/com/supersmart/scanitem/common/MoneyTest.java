package com.supersmart.scanitem.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void weightedPriceRoundsHalfUpToTheAgora() {
        // 7.90/kg x 1.250 kg = 9.875 -> 9.88
        assertThat(Money.weightedPrice(790, 1250)).isEqualTo(988);
        // 5.90/kg x 0.800 kg = 4.72 exactly
        assertThat(Money.weightedPrice(590, 800)).isEqualTo(472);
        // 59.90/kg x 0.350 kg = 20.965 -> 20.97
        assertThat(Money.weightedPrice(5990, 350)).isEqualTo(2097);
        // 0.01/kg x 0.001 kg = 0.00001 -> 0.00
        assertThat(Money.weightedPrice(1, 1)).isZero();
    }

    @Test
    void roundingIsHalfUpNotBankers() {
        assertThat(Money.roundToAgora(new BigDecimal("2.5"))).isEqualTo(3);  // HALF_EVEN would give 2
        assertThat(Money.roundToAgora(new BigDecimal("3.5"))).isEqualTo(4);
        assertThat(Money.roundToAgora(new BigDecimal("3.49"))).isEqualTo(3);
    }

    @Test
    void shekelConversionKeepsTwoDecimals() {
        assertThat(Money.toShekels(590)).hasToString("5.90");
        assertThat(Money.toShekels(0)).hasToString("0.00");
        assertThat(Money.fromShekels(new BigDecimal("5.9"))).isEqualTo(590);
    }

    @Test
    void fromShekelsRejectsFractionsOfAnAgora() {
        assertThatThrownBy(() -> Money.fromShekels(new BigDecimal("5.905"))).isInstanceOf(ArithmeticException.class);
    }

    @Test
    void whyNotDouble() {
        // The classic reason: binary floating point cannot represent these exactly.
        assertThat(0.1 + 0.2).isNotEqualTo(0.3);
        assertThat(new BigDecimal("0.1").add(new BigDecimal("0.2"))).isEqualByComparingTo("0.3");
    }
}
