package com.supersmart.scanitem.cart;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

@Entity
@Table(name = "cart")
public class Cart {

    @Id
    private UUID id;

    @Column(name = "branch_id", nullable = false)
    private long branchId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CartStatus status;

    /**
     * Bumped on every change: by scans explicitly via {@link CartWriter#bumpVersion} (under the row lock), and by
     * Hibernate for any change made through this entity (e.g. a future checkout status change), where it acts as an
     * optimistic-lock guard. Clients use it to order responses from several devices.
     */
    @Version
    private long version;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Cart() {
    }

    public UUID getId() {
        return id;
    }

    public long getBranchId() {
        return branchId;
    }

    public CartStatus getStatus() {
        return status;
    }

    public long getVersion() {
        return version;
    }

    public boolean isOpen() {
        return status == CartStatus.OPEN;
    }
}
