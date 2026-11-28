package com.supersmart.scanitem.catalog;

import java.time.Duration;
import java.util.Optional;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.supersmart.scanitem.barcode.ScannedBarcode;
import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import com.supersmart.scanitem.config.AppProperties;
import org.springframework.stereotype.Service;

/**
 * Barcode -> product + branch price, served from a per-pod Caffeine cache.
 * <ul>
 *   <li>Hit: no DB round trip (sub-microsecond). Miss: one indexed query.</li>
 *   <li>Freshness: price updates publish a Postgres NOTIFY on commit; {@link PriceChangeListener} on every pod
 *       evicts the entry. The TTL is only a backstop for missed notifications.</li>
 *   <li>Unknown barcodes are cached briefly ("negative caching") so repeated bad scans do not hit the DB.</li>
 * </ul>
 */
@Service
public class CatalogService {

    /** kind: 'B' = by barcode, 'P' = by PLU (weight labels). */
    record Key(long branchId, char kind, String code) {
    }

    private final CatalogRepository repository;
    private final Cache<Key, Optional<CatalogItem>> cache;

    public CatalogService(CatalogRepository repository, AppProperties properties) {
        this.repository = repository;
        long ttlNanos = Duration.ofSeconds(properties.catalog().ttlSeconds()).toNanos();
        long negativeTtlNanos = Duration.ofSeconds(properties.catalog().negativeTtlSeconds()).toNanos();
        this.cache = Caffeine.newBuilder()
                .maximumSize(properties.catalog().maxSize())
                .expireAfter(new Expiry<Key, Optional<CatalogItem>>() {
                    @Override
                    public long expireAfterCreate(Key key, Optional<CatalogItem> value, long currentTime) {
                        return value.isPresent() ? ttlNanos : negativeTtlNanos;
                    }

                    @Override
                    public long expireAfterUpdate(Key key, Optional<CatalogItem> value, long currentTime, long currentDuration) {
                        return expireAfterCreate(key, value, currentTime);
                    }

                    @Override
                    public long expireAfterRead(Key key, Optional<CatalogItem> value, long currentTime, long currentDuration) {
                        return currentDuration;
                    }
                })
                .build();
    }

    /**
     * Resolves a scanned barcode to a sellable item in the branch, or throws the matching business error.
     */
    public CatalogItem resolve(long branchId, ScannedBarcode barcode) {
        boolean weightLabel = barcode instanceof ScannedBarcode.Weighted;
        CatalogItem item = resolveAnyType(branchId, barcode);
        if (!weightLabel && item.type() == ProductType.WEIGHTED) {
            throw new ApiException(ErrorCode.PRODUCT_TYPE_MISMATCH,
                    item.name() + " is sold by weight; scan the label printed by the scale");
        }
        if (weightLabel && item.type() != ProductType.WEIGHTED) {
            throw new ApiException(ErrorCode.PRODUCT_TYPE_MISMATCH, item.name() + " is not sold by weight");
        }
        return item;
    }

    /** Product + branch price without the scan-specific type check (used by the internal price endpoint). */
    public CatalogItem resolveAnyType(long branchId, ScannedBarcode barcode) {
        CatalogItem item = lookup(branchId, barcode).orElseThrow(() -> new ApiException(ErrorCode.PRODUCT_NOT_FOUND,
                barcode instanceof ScannedBarcode.Weighted weighted
                        ? "No weighed product with PLU " + weighted.plu()
                        : "No product with barcode " + barcode.raw()));
        if (item.priceAgorot() == null) {
            throw new ApiException(ErrorCode.PRODUCT_NOT_SOLD_IN_BRANCH,
                    item.name() + " is not sold in branch " + branchId);
        }
        return item;
    }

    public Optional<CatalogItem> lookup(long branchId, ScannedBarcode barcode) {
        Key key = barcode instanceof ScannedBarcode.Weighted weighted
                ? new Key(branchId, 'P', weighted.plu())
                : new Key(branchId, 'B', barcode.raw());
        return cache.get(key, this::load);
    }

    public void evict(long branchId, String barcode, String plu) {
        cache.invalidate(new Key(branchId, 'B', barcode));
        if (plu != null && !plu.isEmpty()) {
            cache.invalidate(new Key(branchId, 'P', plu));
        }
    }

    public void evictBranch(long branchId) {
        cache.asMap().keySet().removeIf(key -> key.branchId() == branchId);
    }

    public void evictAll() {
        cache.invalidateAll();
    }

    private Optional<CatalogItem> load(Key key) {
        return key.kind() == 'P'
                ? repository.findByPlu(key.branchId(), key.code())
                : repository.findByBarcode(key.branchId(), key.code());
    }
}
