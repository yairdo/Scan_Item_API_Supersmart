package com.supersmart.scanitem.promotion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.Test;

class PromotionEngineTest {

    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    private static final Instant FROM = Instant.parse("2024-01-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2100-01-01T00:00:00Z");

    private static final long BAMBA = 1, MILK = 2, COTTAGE = 3, CHEESE = 6, YOGURT = 9;
    private static final long SNACKS = 1, DAIRY = 2;

    private final PromotionEngine engine = new PromotionEngine(
            List.of(new QuantityForPriceStrategy(), new PercentOffCategoryStrategy()));

    @Test
    void sevenUnitsOfThreeForTwelveAreTwoBundlesAndOneFullPrice() {
        PricingResult result = engine.calculate(
                List.of(unit(BAMBA, SNACKS, 7, 590)),
                List.of(qtyForPrice(1, "3 Bamba for 12", BAMBA, 3, 1200)));

        assertThat(result.subtotalAgorot()).isEqualTo(4130);
        assertThat(result.totalDiscountAgorot()).isEqualTo(1140);           // 2 x (17.70 - 12.00)
        assertThat(result.totalAgorot()).isEqualTo(2990);                   // 2 x 12.00 + 5.90
        assertThat(result.promotions()).containsExactly(
                new AppliedPromotion(1, "3 Bamba for 12", QuantityForPriceStrategy.TYPE, 1140));
    }

    @Test
    void bundleWinsOverPercentWhenItSavesMore() {
        PricingResult result = engine.calculate(
                List.of(unit(MILK, DAIRY, 2, 620)),
                List.of(percentOff(2, "10% dairy", DAIRY, "10"), qtyForPrice(3, "2 milk for 10", MILK, 2, 1000)));

        assertThat(result.promotions()).extracting(AppliedPromotion::promotionId).containsExactly(3L);
        assertThat(result.totalDiscountAgorot()).isEqualTo(240);            // vs 124 with 10%
    }

    @Test
    void percentWinsOverBundleWhenItSavesMore() {
        PricingResult result = engine.calculate(
                List.of(unit(MILK, DAIRY, 2, 500)),
                List.of(percentOff(2, "30% dairy", DAIRY, "30"), qtyForPrice(3, "2 milk for 9.50", MILK, 2, 950)));

        assertThat(result.promotions()).extracting(AppliedPromotion::promotionId).containsExactly(2L);
        assertThat(result.totalDiscountAgorot()).isEqualTo(300);            // vs 50 with the bundle
    }

    @Test
    void unitLeftOutOfTheBundleStillGetsThePercent() {
        PricingResult result = engine.calculate(
                List.of(unit(MILK, DAIRY, 3, 620)),
                List.of(percentOff(2, "10% dairy", DAIRY, "10"), qtyForPrice(3, "2 milk for 10", MILK, 2, 1000)));

        assertThat(result.promotions()).containsExactly(
                new AppliedPromotion(2, "10% dairy", PercentOffCategoryStrategy.TYPE, 62),
                new AppliedPromotion(3, "2 milk for 10", QuantityForPriceStrategy.TYPE, 240));
        assertThat(result.totalAgorot()).isEqualTo(1860 - 302);
    }

    @Test
    void findsTheOptimumWhereGreedyFails() {
        // 4 units at 5.00. Greedy by saving-per-unit picks "3 for 10" (5.00 off) and leaves 1 unit.
        // Optimal is "2 for 7" twice (6.00 off).
        PricingResult result = engine.calculate(
                List.of(unit(BAMBA, SNACKS, 4, 500)),
                List.of(qtyForPrice(1, "3 for 10", BAMBA, 3, 1000), qtyForPrice(2, "2 for 7", BAMBA, 2, 700)));

        assertThat(result.totalDiscountAgorot()).isEqualTo(600);
        assertThat(result.promotions()).extracting(AppliedPromotion::promotionId).containsExactly(2L);
    }

    @Test
    void percentOffCategoryAppliesToWeighedItems() {
        PricingResult result = engine.calculate(
                List.of(weighed(CHEESE, DAIRY, 2097)),
                List.of(percentOff(2, "10% dairy", DAIRY, "10")));

        assertThat(result.totalDiscountAgorot()).isEqualTo(210);             // 209.7 -> 210
    }

    @Test
    void weighedItemsNeverJoinAQuantityBundle() {
        PricingResult result = engine.calculate(
                List.of(weighed(CHEESE, DAIRY, 1000), weighed(CHEESE, DAIRY, 1000)),
                List.of(qtyForPrice(1, "2 for 1", CHEESE, 2, 100)));

        assertThat(result.promotions()).isEmpty();
        assertThat(result.totalAgorot()).isEqualTo(2000);
    }

    @Test
    void percentRoundsOncePerPromotionNotPerUnit() {
        // 3 units at 0.95 with 10% -> exact 28.5 agorot -> 29 (per-unit rounding would give 3 x 10 = 30)
        PricingResult result = engine.calculate(
                List.of(unit(COTTAGE, DAIRY, 1, 95), unit(MILK, DAIRY, 1, 95), unit(YOGURT, DAIRY, 1, 95)),
                List.of(percentOff(2, "10% dairy", DAIRY, "10")));

        assertThat(result.totalDiscountAgorot()).isEqualTo(29);
    }

    @Test
    void supportsFractionalPercentWithoutFloatingPoint() {
        PricingResult result = engine.calculate(
                List.of(unit(MILK, DAIRY, 1, 1000)),
                List.of(percentOff(2, "12.5% dairy", DAIRY, "12.5")));

        assertThat(result.totalDiscountAgorot()).isEqualTo(125);
    }

    @Test
    void bundleThatIsNotCheaperIsIgnored() {
        PricingResult result = engine.calculate(
                List.of(unit(BAMBA, SNACKS, 3, 300)),
                List.of(qtyForPrice(1, "3 for 12", BAMBA, 3, 1200)));

        assertThat(result.promotions()).isEmpty();
        assertThat(result.totalAgorot()).isEqualTo(900);
    }

    @Test
    void unitsScannedAtDifferentPricesStillFormABundle() {
        // price changed mid-cart: 2 x 5.90 (old) + 1 x 6.50 (new) -> one bundle at 12.00
        PricingResult result = engine.calculate(
                List.of(unit(BAMBA, SNACKS, 2, 590), unit(BAMBA, SNACKS, 1, 650)),
                List.of(qtyForPrice(1, "3 for 12", BAMBA, 3, 1200)));

        assertThat(result.subtotalAgorot()).isEqualTo(1830);
        assertThat(result.totalAgorot()).isEqualTo(1200);
    }

    @Test
    void bundleTakesTheMostExpensiveUnitsAndPercentTheRest() {
        // 3 milk: 2 at 8.00, 1 at 6.00. Best: bundle(8+8) -> save 6.00, 10% on 6.00 -> 0.60.
        PricingResult result = engine.calculate(
                List.of(unit(MILK, DAIRY, 1, 600), unit(MILK, DAIRY, 2, 800)),
                List.of(percentOff(2, "10% dairy", DAIRY, "10"), qtyForPrice(3, "2 milk for 10", MILK, 2, 1000)));

        assertThat(result.totalDiscountAgorot()).isEqualTo(660);
    }

    @Test
    void resultDoesNotDependOnScanOrder() {
        List<PricingItem> lines = new ArrayList<>(List.of(
                unit(BAMBA, SNACKS, 4, 590), unit(BAMBA, SNACKS, 1, 650), unit(MILK, DAIRY, 3, 620),
                unit(COTTAGE, DAIRY, 2, 549), weighed(CHEESE, DAIRY, 2097), weighed(CHEESE, DAIRY, 1234)));
        List<PromotionRule> rules = new ArrayList<>(List.of(
                qtyForPrice(1, "3 Bamba for 12", BAMBA, 3, 1200), percentOff(2, "10% dairy", DAIRY, "10"),
                qtyForPrice(3, "2 milk for 10", MILK, 2, 1000)));
        PricingResult expected = engine.calculate(lines, rules);

        Random random = new Random(42);
        for (int i = 0; i < 100; i++) {
            Collections.shuffle(lines, random);
            Collections.shuffle(rules, random);
            assertThat(engine.calculate(lines, rules)).isEqualTo(expected);
        }
    }

    @Test
    void equalSavingsTieBreakIsDeterministic() {
        PricingResult result = engine.calculate(
                List.of(unit(MILK, DAIRY, 2, 500)),
                List.of(qtyForPrice(7, "2 for 9 (b)", MILK, 2, 900), qtyForPrice(5, "2 for 9 (a)", MILK, 2, 900)));

        assertThat(result.promotions()).extracting(AppliedPromotion::promotionId).containsExactly(5L);
    }

    @Test
    void emptyCartAndNoPromotions() {
        assertThat(engine.calculate(List.of(), List.of()))
                .isEqualTo(new PricingResult(0, List.of(), 0, 0));
        assertThat(engine.calculate(List.of(unit(BAMBA, SNACKS, 2, 590)), List.of()).totalAgorot()).isEqualTo(1180);
    }

    @Test
    void unknownTypeAndBrokenConfigAreSkippedNotFatal() {
        PromotionRule unknown = rule(8, "BUY_X_GET_Y", "unknown", "{}");
        PromotionRule broken = rule(9, QuantityForPriceStrategy.TYPE, "broken", "{\"productId\": 1}");

        PricingResult result = engine.calculate(List.of(unit(BAMBA, SNACKS, 3, 590)),
                List.of(unknown, broken, qtyForPrice(1, "3 for 12", BAMBA, 3, 1200)));

        assertThat(result.promotions()).extracting(AppliedPromotion::promotionId).containsExactly(1L);
    }

    @Test
    void newPromotionTypeIsAddedWithoutTouchingTheEngine() {
        PromotionStrategy halfPriceSecondUnit = new PromotionStrategy() {
            public String type() {
                return "SECOND_UNIT_HALF_PRICE";
            }

            public List<Offer> offers(PromotionRule rule, ProductGroup group) {
                if (group.productId() != rule.requireLong("productId")) {
                    return List.of();
                }
                return List.of(new Offer(rule.id(), 2, units ->
                        java.math.BigDecimal.valueOf(units.get(1).priceAgorot()).divide(java.math.BigDecimal.valueOf(2))));
            }
        };
        PromotionEngine extended = new PromotionEngine(
                List.of(new QuantityForPriceStrategy(), new PercentOffCategoryStrategy(), halfPriceSecondUnit));

        PricingResult result = extended.calculate(List.of(unit(BAMBA, SNACKS, 2, 590)),
                List.of(rule(10, "SECOND_UNIT_HALF_PRICE", "2nd half price", "{\"productId\": 1}")));

        assertThat(result.totalDiscountAgorot()).isEqualTo(295);
    }

    @Test
    void validityWindowIsInclusiveStartExclusiveEnd() {
        PromotionRule rule = new PromotionRule(1, "X", "x", FROM, TO, JSON.createObjectNode());

        assertThat(rule.isActiveAt(FROM)).isTrue();
        assertThat(rule.isActiveAt(TO.minusNanos(1))).isTrue();
        assertThat(rule.isActiveAt(TO)).isFalse();
        assertThat(rule.isActiveAt(FROM.minusSeconds(1))).isFalse();
    }

    @Test
    void duplicateStrategyTypeIsRejected() {
        assertThatThrownBy(() -> new PromotionEngine(List.of(new QuantityForPriceStrategy(), new QuantityForPriceStrategy())))
                .isInstanceOf(IllegalStateException.class);
    }

    private static PricingItem unit(long productId, long categoryId, int quantity, long priceAgorot) {
        return new PricingItem(productId, categoryId, false, quantity, priceAgorot);
    }

    private static PricingItem weighed(long productId, long categoryId, long lineTotalAgorot) {
        return new PricingItem(productId, categoryId, true, 1, lineTotalAgorot);
    }

    private static PromotionRule qtyForPrice(long id, String name, long productId, int quantity, long priceAgorot) {
        return rule(id, QuantityForPriceStrategy.TYPE, name,
                "{\"productId\": %d, \"quantity\": %d, \"priceAgorot\": %d}".formatted(productId, quantity, priceAgorot));
    }

    private static PromotionRule percentOff(long id, String name, long categoryId, String percent) {
        return rule(id, PercentOffCategoryStrategy.TYPE, name,
                "{\"categoryId\": %d, \"percent\": %s}".formatted(categoryId, percent));
    }

    private static PromotionRule rule(long id, String type, String name, String config) {
        try {
            return new PromotionRule(id, type, name, FROM, TO, JSON.readTree(config));
        } catch (Exception e) {
            throw new IllegalArgumentException(e);
        }
    }
}
