package com.supersmart.scanitem.scan;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import com.supersmart.scanitem.barcode.BarcodeParser;
import com.supersmart.scanitem.barcode.ScannedBarcode;
import com.supersmart.scanitem.idempotency.IdempotencyKeyId;
import com.supersmart.scanitem.idempotency.IdempotencyRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/**
 * Orchestrates a scan. Cheapest checks first, the DB transaction last:
 * <ol>
 *   <li>Parse and validate the barcode (no I/O).</li>
 *   <li>Fast replay: if this key already completed, return the stored response. No lock, one PK read.
 *       Most retries from a flaky WiFi end here.</li>
 *   <li>Merge with an identical request already in flight on this pod.</li>
 *   <li>Per-pod bulkhead, then the per-cart in-pod gate, then the DB transaction.</li>
 * </ol>
 */
@Service
public class ScanService {

    private final ScanTransaction transaction;
    private final IdempotencyRepository idempotency;
    private final InFlightRequests inFlight;
    private final ScanBulkhead bulkhead;
    private final CartLocalGate gate;

    public ScanService(ScanTransaction transaction, IdempotencyRepository idempotency, InFlightRequests inFlight,
                       ScanBulkhead bulkhead, CartLocalGate gate) {
        this.transaction = transaction;
        this.idempotency = idempotency;
        this.inFlight = inFlight;
        this.bulkhead = bulkhead;
        this.gate = gate;
    }

    public ScanOutcome scan(UUID cartId, UUID idemKey, String rawBarcode) {
        ScannedBarcode barcode = BarcodeParser.parse(rawBarcode);
        String requestHash = sha256(barcode.raw());

        Optional<ScanOutcome> completed = findCompleted(cartId, idemKey, requestHash);
        if (completed.isPresent()) {
            return completed.get();
        }
        return inFlight.runOnce(cartId, idemKey, requestHash,
                () -> bulkhead.call(() -> gate.call(cartId,
                        () -> scanOnce(cartId, idemKey, barcode, requestHash))));
    }

    private ScanOutcome scanOnce(UUID cartId, UUID idemKey, ScannedBarcode barcode, String requestHash) {
        try {
            return transaction.scan(cartId, idemKey, barcode, requestHash);
        } catch (DataIntegrityViolationException e) {
            // Last line of defense: another writer committed the same (cart, key) first. The primary key rejected
            // our insert and our whole transaction rolled back, so nothing was applied twice. Return their result.
            // Handled here, OUTSIDE the transaction: in Postgres a transaction is unusable after an error.
            return findCompleted(cartId, idemKey, requestHash).orElseThrow(() -> e);
        }
    }

    private Optional<ScanOutcome> findCompleted(UUID cartId, UUID idemKey, String requestHash) {
        return idempotency.findById(new IdempotencyKeyId(cartId, idemKey))
                .map(record -> ScanOutcome.replay(record.responseFor(requestHash)));
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
