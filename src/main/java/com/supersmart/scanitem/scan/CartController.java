package com.supersmart.scanitem.scan;

import java.util.UUID;

import com.supersmart.scanitem.cart.CartQueryService;
import com.supersmart.scanitem.cart.CartViews;
import com.supersmart.scanitem.common.GlobalExceptionHandler;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/carts")
public class CartController {

    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    public record ScanRequest(@NotBlank @Size(max = 32) String barcode) {
    }

    private final ScanService scanService;
    private final CartQueryService cartQueries;

    public CartController(ScanService scanService, CartQueryService cartQueries) {
        this.scanService = scanService;
        this.cartQueries = cartQueries;
    }

    /**
     * Scan an item into a cart. Returns the stored JSON as-is so a replay is byte-identical to the original;
     * the {@value #REPLAYED_HEADER} header tells the client which one it got.
     */
    @PostMapping(path = "/{cartId}/items", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> scan(@PathVariable UUID cartId,
                                       @RequestHeader(GlobalExceptionHandler.IDEMPOTENCY_HEADER) UUID idempotencyKey,
                                       @Valid @RequestBody ScanRequest request) {
        ScanOutcome outcome = scanService.scan(cartId, idempotencyKey, request.barcode());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(REPLAYED_HEADER, String.valueOf(outcome.replayed()))
                .body(outcome.body());
    }

    @GetMapping("/{cartId}")
    public CartViews.CartView get(@PathVariable UUID cartId) {
        return cartQueries.get(cartId);
    }
}
