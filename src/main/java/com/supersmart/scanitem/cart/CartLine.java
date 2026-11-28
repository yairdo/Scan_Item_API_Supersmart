package com.supersmart.scanitem.cart;

import java.time.Instant;
import java.util.UUID;

import com.supersmart.scanitem.catalog.ProductType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A cart line snapshots what the shopper saw at scan time: name, category and price. Later catalog or price
 * changes do not touch existing lines. Written with SQL by {@link CartWriter} (atomic upsert), read with JPA.
 */
@Entity
@Table(name = "cart_line")
public class CartLine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "cart_id", nullable = false)
    private UUID cartId;

    @Column(name = "product_id", nullable = false)
    private long productId;

    @Column(nullable = false)
    private String barcode;

    @Column(name = "product_name", nullable = false)
    private String productName;

    @Column(name = "category_id", nullable = false)
    private long categoryId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProductType type;

    private Integer quantity;

    @Column(name = "weight_grams")
    private Integer weightGrams;

    @Column(name = "unit_price_agorot", nullable = false)
    private long unitPriceAgorot;

    @Column(name = "line_total_agorot", nullable = false)
    private long lineTotalAgorot;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected CartLine() {
    }

    public Long getId() {
        return id;
    }

    public UUID getCartId() {
        return cartId;
    }

    public long getProductId() {
        return productId;
    }

    public String getBarcode() {
        return barcode;
    }

    public String getProductName() {
        return productName;
    }

    public long getCategoryId() {
        return categoryId;
    }

    public ProductType getType() {
        return type;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public Integer getWeightGrams() {
        return weightGrams;
    }

    public long getUnitPriceAgorot() {
        return unitPriceAgorot;
    }

    public long getLineTotalAgorot() {
        return lineTotalAgorot;
    }
}
