package com.supersmart.scanitem.promotion;

import java.math.BigDecimal;
import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Immutable, persistence-free view of a promotion as the engine sees it.
 * {@code config} is type-specific; decimals are parsed as BigDecimal (never double).
 */
public record PromotionRule(long id, String type, String name, Instant validFrom, Instant validTo, JsonNode config) {

    /** Validity window is [validFrom, validTo): inclusive start, exclusive end. */
    public boolean isActiveAt(Instant moment) {
        return !moment.isBefore(validFrom) && moment.isBefore(validTo);
    }

    public long requireLong(String field) {
        JsonNode node = config.get(field);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new IllegalArgumentException("Promotion " + id + ": '" + field + "' must be an integer");
        }
        return node.longValue();
    }

    public BigDecimal requireDecimal(String field) {
        JsonNode node = config.get(field);
        if (node == null || !node.isNumber()) {
            throw new IllegalArgumentException("Promotion " + id + ": '" + field + "' must be a number");
        }
        return node.decimalValue();
    }
}
