package com.supersmart.scanitem.scan;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.supersmart.scanitem.barcode.ScannedBarcode;
import com.supersmart.scanitem.cart.Cart;
import com.supersmart.scanitem.cart.CartLine;
import com.supersmart.scanitem.cart.CartLineRepository;
import com.supersmart.scanitem.cart.CartWriter;
import com.supersmart.scanitem.cart.CartRepository;
import com.supersmart.scanitem.cart.CartViews;
import com.supersmart.scanitem.catalog.CatalogItem;
import com.supersmart.scanitem.catalog.CatalogService;
import com.supersmart.scanitem.catalog.ProductType;
import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.config.AppProperties;
import com.supersmart.scanitem.idempotency.IdempotencyKeyId;
import com.supersmart.scanitem.idempotency.IdempotencyRecord;
import com.supersmart.scanitem.idempotency.IdempotencyRepository;
import com.supersmart.scanitem.promotion.PricingResult;
import com.supersmart.scanitem.promotion.PromotionCatalog;
import com.supersmart.scanitem.promotion.PromotionEngine;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The scan transaction. A separate bean from {@link ScanService} so the {@code @Transactional} proxy really applies
 * (a call from inside the same class would bypass it).
 *
 * <pre>
 * BEGIN
 *   SET LOCAL lock_timeout
 *   SELECT cart FOR UPDATE                -- serializes scans of this cart across all pods
 *   SELECT idempotency record             -- after the lock: sees a concurrent duplicate that just committed
 *     found -> return stored response     -- before the status check: a retry of a successful scan still succeeds
 *   cart must be OPEN
 *   resolve product + price (cache)
 *   upsert / insert line
 *   bump cart version
 *   recalculate promotions from all lines
 *   INSERT idempotency record (PK = final guard)
 * COMMIT
 * </pre>
 */
@Service
public class ScanTransaction {

    private final CartRepository carts;
    private final CartLineRepository lines;
    private final CartWriter writer;
    private final IdempotencyRepository idempotency;
    private final CatalogService catalog;
    private final PromotionCatalog promotions;
    private final PromotionEngine engine;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final Clock clock;
    private final String lockTimeout;

    public ScanTransaction(CartRepository carts, CartLineRepository lines, CartWriter writer,
                           IdempotencyRepository idempotency, CatalogService catalog, PromotionCatalog promotions,
                           PromotionEngine engine, JdbcTemplate jdbc, ObjectMapper json, Clock clock,
                           AppProperties properties) {
        this.carts = carts;
        this.lines = lines;
        this.writer = writer;
        this.idempotency = idempotency;
        this.catalog = catalog;
        this.promotions = promotions;
        this.engine = engine;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.lockTimeout = properties.scan().lockTimeoutMs() + "ms";
    }

    @Transactional(timeoutString = "${app.scan.tx-timeout-seconds}")
    public ScanOutcome scan(UUID cartId, UUID idemKey, ScannedBarcode barcode, String requestHash) {
        // is_local = true -> applies to this transaction only, connection returns to the pool clean
        jdbc.queryForObject("SELECT set_config('lock_timeout', ?, true)", String.class, lockTimeout);

        Cart cart = carts.findByIdForUpdate(cartId)
                .orElseThrow(() -> new ApiException(ErrorCode.CART_NOT_FOUND, "Cart " + cartId + " does not exist"));

        Optional<IdempotencyRecord> done = idempotency.findById(new IdempotencyKeyId(cartId, idemKey));
        if (done.isPresent()) {
            return ScanOutcome.replay(done.get().responseFor(requestHash));
        }

        if (!cart.isOpen()) {
            throw new ApiException(ErrorCode.CART_NOT_OPEN, "Cart " + cartId + " is " + cart.getStatus());
        }

        // Price at scan time: the price read here is the price stored on the line and charged.
        CatalogItem item = catalog.resolve(cart.getBranchId(), barcode);
        long lineId = item.type() == ProductType.WEIGHTED
                ? writer.addWeighted(cartId, item, (ScannedBarcode.Weighted) barcode)
                : writer.addUnit(cartId, item);

        Instant now = clock.instant();
        long cartVersion = writer.bumpVersion(cartId, now);

        List<CartLine> cartLines = lines.findByCartIdOrderByIdAsc(cartId);
        PricingResult pricing = engine.calculate(CartViews.pricingItems(cartLines),
                promotions.activeFor(cart.getBranchId(), now));
        CartLine scanned = cartLines.stream()
                .filter(l -> l.getId() == lineId)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Line " + lineId + " not found after write"));

        String body = serialize(new CartViews.ScanResponse(cartId, cartVersion, CartViews.line(scanned),
                CartViews.summary(cart, pricing)));
        idempotency.saveAndFlush(new IdempotencyRecord(cartId, idemKey, requestHash, body, now));
        return ScanOutcome.fresh(body);
    }

    private String serialize(CartViews.ScanResponse response) {
        try {
            return json.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize scan response", e);
        }
    }
}
