package com.supersmart.scanitem.idempotency;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

/** Composite id: keys are scoped per cart, so a key can never be replayed against another cart. */
public class IdempotencyKeyId implements Serializable {

    private UUID cartId;
    private UUID idemKey;

    protected IdempotencyKeyId() {
    }

    public IdempotencyKeyId(UUID cartId, UUID idemKey) {
        this.cartId = cartId;
        this.idemKey = idemKey;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof IdempotencyKeyId other && cartId.equals(other.cartId) && idemKey.equals(other.idemKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(cartId, idemKey);
    }
}
