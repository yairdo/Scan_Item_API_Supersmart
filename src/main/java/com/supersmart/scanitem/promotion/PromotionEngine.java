package com.supersmart.scanitem.promotion;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.supersmart.scanitem.common.Money;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Computes subtotal, applied promotions and total for a cart.
 *
 * <h2>Algorithm</h2>
 * <ol>
 *   <li>Expand lines into units and group them by product. Sort each group by price descending.</li>
 *   <li>For each group, every strategy returns its {@link Offer}s: "consume k units, save s".</li>
 *   <li>Dynamic programming over the sorted units: {@code best[i]} = max savings using the first i units, where
 *       the i-th unit is either paid in full or ends a block of k consecutive units consumed by one offer.
 *       Every unit is in at most one offer, so promotions never stack.</li>
 *   <li>Sum the exact savings per promotion, round once per promotion (HALF_UP), and total.</li>
 * </ol>
 *
 * <h2>Optimality</h2>
 * Exact for every promotion whose savings depend only on units of a single product (both current types).
 * Bundle savings weight every unit by 1 and percentage savings by p&lt;1. By the rearrangement inequality, an
 * optimal assignment gives bundles the most expensive units, then percentages, and leaves the rest. That
 * assignment consists of contiguous blocks of the price-sorted list, which the DP searches exhaustively.
 * The optimum is over exact amounts; rounding is applied afterwards (at most half an agora per promotion).
 *
 * <h2>Determinism</h2>
 * Groups are ordered by product id, units by price, offers by promotion id, and ties keep the earlier option
 * (no promotion, then the lower promotion id). Scan order never affects the result.
 */
@Component
public class PromotionEngine {

    private static final Logger log = LoggerFactory.getLogger(PromotionEngine.class);
    private static final Comparator<PricedUnit> UNIT_ORDER = Comparator
            .comparingLong(PricedUnit::priceAgorot).reversed()
            .thenComparing(PricedUnit::weighted);

    private final Map<String, PromotionStrategy> strategies = new HashMap<>();

    public PromotionEngine(Collection<PromotionStrategy> strategies) {
        for (PromotionStrategy strategy : strategies) {
            if (this.strategies.putIfAbsent(strategy.type(), strategy) != null) {
                throw new IllegalStateException("Two strategies registered for type " + strategy.type());
            }
        }
    }

    public PricingResult calculate(List<PricingItem> items, List<PromotionRule> activeRules) {
        long subtotal = items.stream().mapToLong(PricingItem::totalAgorot).sum();

        List<PromotionRule> rules = activeRules.stream()
                .filter(this::isSupported)
                .sorted(Comparator.comparingLong(PromotionRule::id))
                .toList();

        Map<Long, BigDecimal> exactSavingsByPromotion = new TreeMap<>();
        for (ProductGroup group : groupByProduct(items)) {
            List<Offer> offers = offersFor(group, rules);
            if (!offers.isEmpty()) {
                applyBestCombination(group.units(), offers, exactSavingsByPromotion);
            }
        }

        Map<Long, PromotionRule> rulesById = new HashMap<>();
        rules.forEach(rule -> rulesById.put(rule.id(), rule));
        List<AppliedPromotion> applied = new ArrayList<>();
        long totalDiscount = 0;
        for (Map.Entry<Long, BigDecimal> entry : exactSavingsByPromotion.entrySet()) {
            long rounded = Money.roundToAgora(entry.getValue());
            if (rounded > 0) {
                PromotionRule rule = rulesById.get(entry.getKey());
                applied.add(new AppliedPromotion(rule.id(), rule.name(), rule.type(), rounded));
                totalDiscount += rounded;
            }
        }
        totalDiscount = Math.min(totalDiscount, subtotal); // defensive: never a negative total
        return new PricingResult(subtotal, List.copyOf(applied), totalDiscount, subtotal - totalDiscount);
    }

    private boolean isSupported(PromotionRule rule) {
        if (strategies.containsKey(rule.type())) {
            return true;
        }
        log.warn("Ignoring promotion {}: no strategy for type {}", rule.id(), rule.type());
        return false;
    }

    private static List<ProductGroup> groupByProduct(List<PricingItem> items) {
        Map<Long, List<PricedUnit>> unitsByProduct = new TreeMap<>();
        Map<Long, Long> categoryByProduct = new HashMap<>();
        for (PricingItem item : items) {
            List<PricedUnit> units = unitsByProduct.computeIfAbsent(item.productId(), id -> new ArrayList<>());
            categoryByProduct.put(item.productId(), item.categoryId());
            for (int i = 0; i < item.quantity(); i++) {
                units.add(new PricedUnit(item.productId(), item.categoryId(), item.weighted(), item.unitAmountAgorot()));
            }
        }
        List<ProductGroup> groups = new ArrayList<>(unitsByProduct.size());
        unitsByProduct.forEach((productId, units) -> {
            units.sort(UNIT_ORDER);
            groups.add(new ProductGroup(productId, categoryByProduct.get(productId), List.copyOf(units)));
        });
        return groups;
    }

    private List<Offer> offersFor(ProductGroup group, List<PromotionRule> rules) {
        List<Offer> offers = new ArrayList<>();
        for (PromotionRule rule : rules) {
            try {
                offers.addAll(strategies.get(rule.type()).offers(rule, group));
            } catch (IllegalArgumentException invalidConfig) {
                // Fail safe: a misconfigured promotion must not break scanning; the shopper pays the regular price.
                log.warn("Skipping misconfigured promotion: {}", invalidConfig.getMessage());
            }
        }
        return offers;
    }

    /** DP over the price-sorted units of one product; adds the chosen offers' exact savings to {@code totals}. */
    private static void applyBestCombination(List<PricedUnit> units, List<Offer> offers, Map<Long, BigDecimal> totals) {
        int n = units.size();
        BigDecimal[] best = new BigDecimal[n + 1];
        Offer[] chosen = new Offer[n + 1];
        BigDecimal[] chosenSavings = new BigDecimal[n + 1];
        best[0] = BigDecimal.ZERO;
        for (int i = 1; i <= n; i++) {
            best[i] = best[i - 1]; // unit i-1 at full price
            for (Offer offer : offers) {
                int k = offer.size();
                if (k > i) {
                    continue;
                }
                BigDecimal saving = offer.savings().apply(units.subList(i - k, i));
                if (saving.signum() <= 0) {
                    continue;
                }
                BigDecimal candidate = best[i - k].add(saving);
                if (candidate.compareTo(best[i]) > 0) { // strict: ties keep the earlier option -> deterministic
                    best[i] = candidate;
                    chosen[i] = offer;
                    chosenSavings[i] = saving;
                }
            }
        }
        int i = n;
        while (i > 0) {
            Offer offer = chosen[i];
            if (offer == null) {
                i--;
            } else {
                totals.merge(offer.promotionId(), chosenSavings[i], BigDecimal::add);
                i -= offer.size();
            }
        }
    }
}
