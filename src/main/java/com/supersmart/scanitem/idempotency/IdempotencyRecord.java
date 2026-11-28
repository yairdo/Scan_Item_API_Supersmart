package com.supersmart.scanitem.idempotency;

import java.time.Instant;
import java.util.UUID;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.springframework.data.domain.Persistable;

/**
 * The stored outcome of a successful scan, written in the same transaction as the cart change.
 * Either both commit or neither does.
 */
@Entity
@Table(name = "idempotency_record")
@IdClass(IdempotencyKeyId.class)
public class IdempotencyRecord implements Persistable<IdempotencyKeyId> {

    @Id
    @Column(name = "cart_id")
    private UUID cartId;

    @Id
    @Column(name = "idem_key")
    private UUID idemKey;

    /** SHA-256 of the request body; detects a key reused for a different request. */
    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    /** Exact JSON returned the first time; replays return these same bytes. */
    @Column(name = "response_body", nullable = false, columnDefinition = "text")
    private String responseBody;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Transient
    private boolean isNew = true;

    protected IdempotencyRecord() {
    }

    public IdempotencyRecord(UUID cartId, UUID idemKey, String requestHash, String responseBody, Instant createdAt) {
        this.cartId = cartId;
        this.idemKey = idemKey;
        this.requestHash = requestHash;
        this.responseBody = responseBody;
        this.createdAt = createdAt;
    }

    /**
     * Returns the stored response if this record belongs to the same request, else rejects the key reuse.
     */
    public String responseFor(String requestHashOfRetry) {
        if (!requestHash.equals(requestHashOfRetry)) {
            throw new ApiException(ErrorCode.IDEMPOTENCY_KEY_REUSED,
                    "Idempotency-Key " + idemKey + " was already used for a different barcode on this cart");
        }
        return responseBody;
    }

    @Override
    public IdempotencyKeyId getId() {
        return new IdempotencyKeyId(cartId, idemKey);
    }

    /** Always INSERT (never merge/SELECT-then-INSERT): a duplicate must hit the primary key and fail. */
    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        isNew = false;
    }
}
