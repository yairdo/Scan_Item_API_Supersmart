package com.supersmart.scanitem.barcode;

/** GS1 check digit (EAN-8 / UPC-A / EAN-13 / GTIN-14 all use the same algorithm, counted from the right). */
public final class Gtin {

    private Gtin() {
    }

    /** Check digit for the given data digits (the full code without its last digit). */
    public static int checkDigit(String dataDigits) {
        int sum = 0;
        int weight = 3; // the data digit closest to the check digit has weight 3
        for (int i = dataDigits.length() - 1; i >= 0; i--) {
            sum += (dataDigits.charAt(i) - '0') * weight;
            weight = (weight == 3) ? 1 : 3;
        }
        return (10 - sum % 10) % 10;
    }

    public static boolean hasValidCheckDigit(String code) {
        int last = code.length() - 1;
        return checkDigit(code.substring(0, last)) == code.charAt(last) - '0';
    }
}
