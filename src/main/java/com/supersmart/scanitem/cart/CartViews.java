package com.supersmart.scanitem.cart;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.supersmart.scanitem.catalog.ProductType;
import com.supersmart.scanitem.common.Money;
import com.supersmart.scanitem.promotion.PricingItem;
import com.supersmart.scanitem.promotion.PricingResult;

/** API response shapes. Amounts are ILS with exactly two decimals (e.g. 5.90). */
public final class CartViews {

    private CartViews() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LineView(long lineId, String barcode, String name, ProductType type,
                           Integer quantity, BigDecimal weightKg,
                           BigDecimal unitPrice, String priceUnit, BigDecimal lineTotal) {
    }

    public record PromotionView(long promotionId, String name, BigDecimal savings) {
    }

    public record CartSummary(String status, BigDecimal subtotal, List<PromotionView> promotions,
                              BigDecimal totalDiscount, BigDecimal total, String currency) {
    }

    /** Response of POST /carts/{cartId}/items. */
    public record ScanResponse(UUID cartId, long cartVersion, LineView line, CartSummary cart) {
    }

    /** Response of GET /carts/{cartId}. */
    public record CartView(UUID cartId, long branchId, long cartVersion, List<LineView> lines, CartSummary summary) {
    }

    public static LineView line(CartLine line) {
        boolean weighted = line.getType() == ProductType.WEIGHTED;
        return new LineView(
                line.getId(),
                line.getBarcode(),
                line.getProductName(),
                line.getType(),
                weighted ? null : line.getQuantity(),
                weighted ? BigDecimal.valueOf(line.getWeightGrams(), 3) : null,
                Money.toShekels(line.getUnitPriceAgorot()),
                weighted ? "PER_KG" : "PER_UNIT",
                Money.toShekels(line.getLineTotalAgorot()));
    }

    public static CartSummary summary(Cart cart, PricingResult pricing) {
        return new CartSummary(
                cart.getStatus().name(),
                Money.toShekels(pricing.subtotalAgorot()),
                pricing.promotions().stream()
                        .map(p -> new PromotionView(p.promotionId(), p.name(), Money.toShekels(p.savingsAgorot())))
                        .toList(),
                Money.toShekels(pricing.totalDiscountAgorot()),
                Money.toShekels(pricing.totalAgorot()),
                "ILS");
    }

    public static List<PricingItem> pricingItems(List<CartLine> lines) {
        return lines.stream()
                .map(l -> l.getType() == ProductType.WEIGHTED
                        ? new PricingItem(l.getProductId(), l.getCategoryId(), true, 1, l.getLineTotalAgorot())
                        : new PricingItem(l.getProductId(), l.getCategoryId(), false, l.getQuantity(), l.getUnitPriceAgorot()))
                .toList();
    }
}
