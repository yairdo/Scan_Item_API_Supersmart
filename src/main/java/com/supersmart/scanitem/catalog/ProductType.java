package com.supersmart.scanitem.catalog;

public enum ProductType {
    /** Sold per item; price is per unit. */
    UNIT,
    /** Sold by weight; price is per kg; scanned via a weight label (prefix 20 + PLU). */
    WEIGHTED
}
