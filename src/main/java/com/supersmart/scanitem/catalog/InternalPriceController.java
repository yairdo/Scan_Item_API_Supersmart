package com.supersmart.scanitem.catalog;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.supersmart.scanitem.barcode.BarcodeParser;
import com.supersmart.scanitem.common.Money;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Internal endpoints (would sit behind service-to-service auth / a private ingress in production).
 */
@RestController
@RequestMapping("/internal")
public class InternalPriceController {

    public record PriceUpdateRequest(@NotNull Long branchId,
                                     Instant posUpdatedAt,
                                     @NotEmpty @Size(max = 10_000) List<@Valid @NotNull ItemRequest> items) {
    }

    public record ItemRequest(@NotBlank String barcode, BigDecimal price) {
    }

    public record ProductPriceView(long branchId, String barcode, String plu, String name, ProductType type,
                                   BigDecimal price, String priceUnit) {
    }

    private final PriceUpdateService priceUpdates;
    private final CatalogService catalog;

    public InternalPriceController(PriceUpdateService priceUpdates, CatalogService catalog) {
        this.priceUpdates = priceUpdates;
        this.catalog = catalog;
    }

    /** Simulates the POS: update one or many prices of one branch. */
    @PostMapping("/prices")
    public PriceUpdateService.Result updatePrices(@Valid @RequestBody PriceUpdateRequest request) {
        List<PriceUpdateService.Item> items = request.items().stream()
                .map(i -> new PriceUpdateService.Item(i.barcode().trim(), i.price()))
                .toList();
        return priceUpdates.update(request.branchId(), request.posUpdatedAt(), items);
    }

    /** Price as THIS pod currently serves it (through its cache). Useful to observe cross-pod invalidation. */
    @GetMapping("/branches/{branchId}/products/{barcode}")
    public ProductPriceView productPrice(@PathVariable long branchId, @PathVariable String barcode) {
        CatalogItem item = catalog.resolveAnyType(branchId, BarcodeParser.parse(barcode));
        return new ProductPriceView(branchId, item.barcode(), item.plu(), item.name(), item.type(),
                Money.toShekels(item.priceAgorot()), item.type() == ProductType.WEIGHTED ? "PER_KG" : "PER_UNIT");
    }
}
