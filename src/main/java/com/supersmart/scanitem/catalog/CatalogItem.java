package com.supersmart.scanitem.catalog;

/**
 * Product + its price in one branch, as read on the hot path.
 *
 * @param priceAgorot price per unit (UNIT) or per kg (WEIGHTED); {@code null} when the product is not sold in the branch
 */
public record CatalogItem(long productId, String barcode, String plu, String name, long categoryId, ProductType type,
                          Long priceAgorot) {
}
