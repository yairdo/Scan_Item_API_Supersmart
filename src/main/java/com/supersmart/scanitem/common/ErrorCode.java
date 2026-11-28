package com.supersmart.scanitem.common;

import org.springframework.http.HttpStatus;

/** Every error the API can return. The enum name is the stable machine-readable {@code code} in the body. */
public enum ErrorCode {
    MALFORMED_JSON(HttpStatus.BAD_REQUEST, "Malformed JSON body", false),
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Request validation failed", false),
    MISSING_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "Idempotency-Key header is required", false),
    INVALID_IDEMPOTENCY_KEY(HttpStatus.BAD_REQUEST, "Idempotency-Key must be a UUID", false),
    INVALID_CART_ID(HttpStatus.BAD_REQUEST, "Cart id must be a UUID", false),
    INVALID_BARCODE_FORMAT(HttpStatus.BAD_REQUEST, "Invalid barcode format", false),
    INVALID_BARCODE_CHECKSUM(HttpStatus.BAD_REQUEST, "Invalid barcode check digit", false),
    INVALID_WEIGHT(HttpStatus.BAD_REQUEST, "Invalid weight in barcode", false),
    INVALID_PRICE(HttpStatus.BAD_REQUEST, "Invalid price", false),

    CART_NOT_FOUND(HttpStatus.NOT_FOUND, "Cart not found", false),
    PRODUCT_NOT_FOUND(HttpStatus.NOT_FOUND, "Product not found", false),
    PRODUCT_NOT_SOLD_IN_BRANCH(HttpStatus.NOT_FOUND, "Product is not sold in this branch", false),
    BRANCH_NOT_FOUND(HttpStatus.NOT_FOUND, "Branch not found", false),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found", false),

    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed", false),

    CART_NOT_OPEN(HttpStatus.CONFLICT, "Cart is not open for scanning", false),
    CART_BUSY(HttpStatus.CONFLICT, "Cart is busy, retry with the same Idempotency-Key", true),
    STALE_PRICE_UPDATE(HttpStatus.CONFLICT, "Price update is older than the current price", false),

    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Content-Type must be application/json", false),

    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY, "Idempotency-Key was already used for a different request", false),
    PRODUCT_TYPE_MISMATCH(HttpStatus.UNPROCESSABLE_ENTITY, "Barcode type does not match the product type", false),

    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error", true),
    SERVICE_OVERLOADED(HttpStatus.SERVICE_UNAVAILABLE, "Service is overloaded, retry shortly", true),
    REQUEST_TIMEOUT(HttpStatus.SERVICE_UNAVAILABLE, "Request did not complete in time and was rolled back", true);

    private final HttpStatus status;
    private final String title;
    private final boolean retryable;

    ErrorCode(HttpStatus status, String title, boolean retryable) {
        this.status = status;
        this.title = title;
        this.retryable = retryable;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }

    /** Retryable errors carry a Retry-After header; the client must retry with the same Idempotency-Key. */
    public boolean retryable() {
        return retryable;
    }
}
