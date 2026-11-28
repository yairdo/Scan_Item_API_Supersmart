package com.supersmart.scanitem.barcode;

/** Result of parsing a scanned barcode. */
public sealed interface ScannedBarcode permits ScannedBarcode.Standard, ScannedBarcode.Weighted {

    /** The barcode exactly as scanned (digits only). */
    String raw();

    /** A regular product barcode, looked up by the product's barcode. */
    record Standard(String raw) implements ScannedBarcode {
    }

    /** A scale label: prefix 20 + 5-digit PLU + 5-digit weight in grams + check digit. Looked up by PLU. */
    record Weighted(String raw, String plu, int grams) implements ScannedBarcode {
    }
}
