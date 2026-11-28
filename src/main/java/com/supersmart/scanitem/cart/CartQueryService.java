package com.supersmart.scanitem.cart;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.promotion.PricingResult;
import com.supersmart.scanitem.promotion.PromotionCatalog;
import com.supersmart.scanitem.promotion.PromotionEngine;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side: no lock, promotions recalculated with what is active now. */
@Service
public class CartQueryService {

    private final CartRepository carts;
    private final CartLineRepository lines;
    private final PromotionCatalog promotions;
    private final PromotionEngine engine;
    private final Clock clock;

    public CartQueryService(CartRepository carts, CartLineRepository lines, PromotionCatalog promotions,
                            PromotionEngine engine, Clock clock) {
        this.carts = carts;
        this.lines = lines;
        this.promotions = promotions;
        this.engine = engine;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CartViews.CartView get(UUID cartId) {
        Cart cart = carts.findById(cartId)
                .orElseThrow(() -> new ApiException(ErrorCode.CART_NOT_FOUND, "Cart " + cartId + " does not exist"));
        List<CartLine> cartLines = lines.findByCartIdOrderByIdAsc(cartId);
        PricingResult pricing = engine.calculate(CartViews.pricingItems(cartLines),
                promotions.activeFor(cart.getBranchId(), clock.instant()));
        return new CartViews.CartView(cart.getId(), cart.getBranchId(), cart.getVersion(),
                cartLines.stream().map(CartViews::line).toList(), CartViews.summary(cart, pricing));
    }
}
