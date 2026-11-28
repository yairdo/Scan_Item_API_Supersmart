package com.supersmart.scanitem.cart;

public enum CartStatus {
    OPEN,
    /** Locked for payment: scans are rejected. */
    CHECKOUT_IN_PROGRESS,
    PAID
}
