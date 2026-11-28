package com.supersmart.scanitem.cart;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import com.supersmart.scanitem.barcode.ScannedBarcode;
import com.supersmart.scanitem.catalog.CatalogItem;
import com.supersmart.scanitem.common.Money;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * SQL writes of a scan, one round trip each. Runs inside the scan transaction (JdbcTemplate joins the JPA
 * transaction), after the cart row lock is held.
 */
@Repository
public class CartWriter {

    /**
     * Every scan bumps the cart version explicitly and atomically. An earlier version relied on JPA dirty-checking
     * ({@code cart.updatedAt = now} -> {@code @Version} increment on flush); when two scans read the same clock
     * value the entity was not dirty and the bump was silently lost. Caught by the 20-concurrent-scans test.
     */
    private static final String BUMP_VERSION = """
            UPDATE cart SET version = version + 1, updated_at = ?
            WHERE id = ?
            RETURNING version
            """;

    /**
     * Repeat scan of a UNIT product at the same price increments the existing line atomically. The conflict target
     * is the partial unique index ux_cart_line_unit, so even without the cart lock two inserts could not create
     * duplicate lines. A different price (POS update between scans) creates a new line.
     */
    private static final String UPSERT_UNIT = """
            INSERT INTO cart_line (cart_id, product_id, barcode, product_name, category_id, type,
                                   quantity, weight_grams, unit_price_agorot, line_total_agorot)
            VALUES (?, ?, ?, ?, ?, 'UNIT', 1, NULL, ?, ?)
            ON CONFLICT (cart_id, product_id, unit_price_agorot) WHERE type = 'UNIT'
            DO UPDATE SET quantity = cart_line.quantity + 1,
                          line_total_agorot = (cart_line.quantity + 1) * cart_line.unit_price_agorot
            RETURNING id
            """;

    /** Every weighed item is its own line (two bags of tomatoes = two lines). */
    private static final String INSERT_WEIGHTED = """
            INSERT INTO cart_line (cart_id, product_id, barcode, product_name, category_id, type,
                                   quantity, weight_grams, unit_price_agorot, line_total_agorot)
            VALUES (?, ?, ?, ?, ?, 'WEIGHTED', NULL, ?, ?, ?)
            RETURNING id
            """;

    private final JdbcTemplate jdbc;

    public CartWriter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return the new cart version */
    public long bumpVersion(UUID cartId, Instant now) {
        return jdbc.queryForObject(BUMP_VERSION, Long.class, now.atOffset(ZoneOffset.UTC), cartId);
    }

    /** @return id of the inserted or incremented line */
    public long addUnit(UUID cartId, CatalogItem item) {
        long price = item.priceAgorot();
        return jdbc.queryForObject(UPSERT_UNIT, Long.class,
                cartId, item.productId(), item.barcode(), item.name(), item.categoryId(), price, price);
    }

    /** @return id of the new line */
    public long addWeighted(UUID cartId, CatalogItem item, ScannedBarcode.Weighted label) {
        long pricePerKg = item.priceAgorot();
        long lineTotal = Money.weightedPrice(pricePerKg, label.grams());
        return jdbc.queryForObject(INSERT_WEIGHTED, Long.class,
                cartId, item.productId(), label.raw(), item.name(), item.categoryId(), label.grams(), pricePerKg, lineTotal);
    }
}
