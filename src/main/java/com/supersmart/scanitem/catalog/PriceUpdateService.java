package com.supersmart.scanitem.catalog;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.common.Money;
import com.supersmart.scanitem.config.AppProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Simulates the POS price feed. One request = one branch, one or many items (a whole category, a full price file).
 *
 * <ul>
 *   <li>Serialized per branch with a transaction-scoped advisory lock, so two imports for the same branch never
 *       interleave. Scans never take this lock: they only read prices (MVCC), so imports never block scanning.</li>
 *   <li>The whole batch is one transaction: a scan sees all old prices or all new prices, never a mix.</li>
 *   <li>Out-of-order POS messages: an item is applied only if its {@code posUpdatedAt} is newer than the stored one.</li>
 *   <li>Cache invalidation is a NOTIFY in the same transaction, delivered to all pods on commit.</li>
 * </ul>
 */
@Service
public class PriceUpdateService {

    public record Item(String barcode, BigDecimal price) {
    }

    public record Result(long branchId, List<String> applied, List<String> stale) {
    }

    private record ProductRef(long id, String barcode, String plu) {
    }

    private static final String UPSERT = """
            INSERT INTO branch_price (branch_id, product_id, price_agorot, pos_updated_at, version)
            VALUES (?, ?, ?, ?, 0)
            ON CONFLICT (branch_id, product_id) DO UPDATE
               SET price_agorot = EXCLUDED.price_agorot,
                   pos_updated_at = EXCLUDED.pos_updated_at,
                   version = branch_price.version + 1
             WHERE branch_price.pos_updated_at < EXCLUDED.pos_updated_at
            """;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final int bulkNotifyThreshold;

    public PriceUpdateService(JdbcTemplate jdbc, Clock clock, AppProperties properties) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.bulkNotifyThreshold = properties.catalog().bulkNotifyThreshold();
    }

    @Transactional
    public Result update(long branchId, Instant posUpdatedAt, List<Item> items) {
        Map<String, Long> pricesByBarcode = validatePrices(items);
        Boolean branchExists = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM branch WHERE id = ?)", Boolean.class, branchId);
        if (!Boolean.TRUE.equals(branchExists)) {
            throw new ApiException(ErrorCode.BRANCH_NOT_FOUND, "Branch " + branchId + " does not exist");
        }
        Map<String, ProductRef> products = findProducts(pricesByBarcode.keySet());

        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> { }, branchId);

        OffsetDateTime posTime = (posUpdatedAt != null ? posUpdatedAt : clock.instant()).atOffset(ZoneOffset.UTC);
        List<String> barcodes = new ArrayList<>(pricesByBarcode.keySet());
        List<Object[]> rows = barcodes.stream()
                .map(barcode -> new Object[]{branchId, products.get(barcode).id(), pricesByBarcode.get(barcode), posTime})
                .toList();
        int[] counts = jdbc.batchUpdate(UPSERT, rows);

        List<String> applied = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            (counts[i] > 0 ? applied : stale).add(barcodes.get(i));
        }
        if (applied.isEmpty()) {
            throw new ApiException(ErrorCode.STALE_PRICE_UPDATE,
                    "All items are older than the stored prices (posUpdatedAt " + posTime + ")");
        }
        notifyPods(branchId, applied, products);
        return new Result(branchId, applied, stale);
    }

    private static Map<String, Long> validatePrices(List<Item> items) {
        Map<String, Long> prices = new HashMap<>();
        for (Item item : items) {
            BigDecimal price = item.price();
            if (price == null || price.signum() <= 0 || price.stripTrailingZeros().scale() > 2) {
                throw new ApiException(ErrorCode.INVALID_PRICE,
                        "Price of " + item.barcode() + " must be positive with at most 2 decimals, got " + price);
            }
            if (prices.put(item.barcode(), Money.fromShekels(price)) != null) {
                throw new ApiException(ErrorCode.VALIDATION_ERROR, "Barcode " + item.barcode() + " appears twice");
            }
        }
        return prices;
    }

    private Map<String, ProductRef> findProducts(Set<String> barcodes) {
        Map<String, ProductRef> found = new HashMap<>();
        jdbc.query("SELECT id, barcode, plu FROM product WHERE barcode = ANY (?)",
                rs -> {
                    found.put(rs.getString("barcode"), new ProductRef(rs.getLong("id"), rs.getString("barcode"), rs.getString("plu")));
                },
                (Object) barcodes.toArray(String[]::new));
        Set<String> missing = new LinkedHashSet<>(barcodes);
        missing.removeAll(found.keySet());
        if (!missing.isEmpty()) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_FOUND, "Unknown barcodes: " + missing);
        }
        return found;
    }

    private void notifyPods(long branchId, List<String> applied, Map<String, ProductRef> products) {
        if (applied.size() > bulkNotifyThreshold) {
            notify(PriceChangeListener.branchPayload(branchId));
            return;
        }
        for (String barcode : applied) {
            ProductRef product = products.get(barcode);
            notify(PriceChangeListener.payload(branchId, product.barcode(), product.plu()));
        }
    }

    private void notify(String payload) {
        jdbc.query("SELECT pg_notify(?, ?)", rs -> { }, PriceChangeListener.CHANNEL, payload);
    }
}
