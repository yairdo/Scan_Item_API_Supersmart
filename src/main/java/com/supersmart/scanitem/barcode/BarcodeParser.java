package com.supersmart.scanitem.barcode;

import java.util.regex.Pattern;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;

/**
 * Pure parsing/validation of scanned barcodes. No I/O, so bad input is rejected before any DB work or locking.
 *
 * <pre>
 * Weighted label (13 digits):  20 | PPPPP | WWWWW | C
 *                              prefix  PLU   grams  EAN-13 check digit
 * </pre>
 */
public final class BarcodeParser {

    static final String WEIGHTED_PREFIX = "20";
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private BarcodeParser() {
    }

    public static ScannedBarcode parse(String input) {
        if (input == null || input.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_BARCODE_FORMAT, "Barcode is empty");
        }
        String code = input.trim();
        if (!DIGITS.matcher(code).matches()) {
            throw new ApiException(ErrorCode.INVALID_BARCODE_FORMAT, "Barcode must contain digits only");
        }
        int length = code.length();
        if (length != 8 && length != 12 && length != 13 && length != 14) {
            throw new ApiException(ErrorCode.INVALID_BARCODE_FORMAT,
                    "Barcode must be 8, 12, 13 or 14 digits (EAN-8, UPC-A, EAN-13, GTIN-14), got " + length);
        }
        if (!Gtin.hasValidCheckDigit(code)) {
            throw new ApiException(ErrorCode.INVALID_BARCODE_CHECKSUM, "Check digit of barcode " + code + " is wrong");
        }
        if (length == 13 && code.startsWith(WEIGHTED_PREFIX)) {
            String plu = code.substring(2, 7);
            int grams = Integer.parseInt(code.substring(7, 12));
            if (grams <= 0) {
                throw new ApiException(ErrorCode.INVALID_WEIGHT, "Weighted barcode " + code + " encodes zero weight");
            }
            return new ScannedBarcode.Weighted(code, plu, grams);
        }
        return new ScannedBarcode.Standard(code);
    }
}
