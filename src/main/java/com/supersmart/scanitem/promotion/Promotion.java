package com.supersmart.scanitem.promotion;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "promotion")
public class Promotion {

    @Id
    private Long id;

    @Column(nullable = false)
    private String type;

    @Column(nullable = false)
    private String name;

    /** null = all branches. */
    @Column(name = "branch_id")
    private Long branchId;

    @Column(name = "valid_from", nullable = false)
    private Instant validFrom;

    @Column(name = "valid_to", nullable = false)
    private Instant validTo;

    /** Raw JSON; parsed with BigDecimal for decimals (see PromotionCatalog) so no value goes through double. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private String config;

    protected Promotion() {
    }

    public Long getId() {
        return id;
    }

    public String getType() {
        return type;
    }

    public String getName() {
        return name;
    }

    public Long getBranchId() {
        return branchId;
    }

    public Instant getValidFrom() {
        return validFrom;
    }

    public Instant getValidTo() {
        return validTo;
    }

    public String getConfig() {
        return config;
    }
}
