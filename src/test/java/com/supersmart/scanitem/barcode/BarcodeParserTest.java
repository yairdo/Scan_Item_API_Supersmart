package com.supersmart.scanitem.barcode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.supersmart.scanitem.common.ApiException;
import com.supersmart.scanitem.common.ErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BarcodeParserTest {

    @Test
    void decodesTheWeightedExampleFromTheSpec() {
        ScannedBarcode parsed = BarcodeParser.parse("2001234012508");

        assertThat(parsed).isEqualTo(new ScannedBarcode.Weighted("2001234012508", "01234", 1250));
    }

    @Test
    void keepsLeadingZerosOfPluAndWeight() {
        ScannedBarcode parsed = BarcodeParser.parse("2004567003502");

        assertThat(parsed).isEqualTo(new ScannedBarcode.Weighted("2004567003502", "04567", 350));
    }

    @Test
    void regularEan13IsAStandardBarcode() {
        assertThat(BarcodeParser.parse("7290001000014")).isEqualTo(new ScannedBarcode.Standard("7290001000014"));
    }

    @Test
    void acceptsOtherGtinLengthsWithValidCheckDigit() {
        assertThat(BarcodeParser.parse("96385074")).isInstanceOf(ScannedBarcode.Standard.class);      // EAN-8
        assertThat(BarcodeParser.parse("036000291452")).isInstanceOf(ScannedBarcode.Standard.class);  // UPC-A
    }

    @Test
    void trimsWhitespace() {
        assertThat(BarcodeParser.parse(" 7290001000014 ")).isEqualTo(new ScannedBarcode.Standard("7290001000014"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2001234012509", "2001234012500", "7290001000015"})
    void rejectsWrongCheckDigit(String barcode) {
        assertError(barcode, ErrorCode.INVALID_BARCODE_CHECKSUM);
    }

    @Test
    void rejectsWeightedBarcodeWithChangedWeightButOldCheckDigit() {
        // weight 1.350 kg with the check digit of the 1.250 kg label -> tampered or misread
        assertError("2001234013508", ErrorCode.INVALID_BARCODE_CHECKSUM);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "abc", "72900010000a4", "123", "12345678901", "123456789012345", "-7290001000014"})
    void rejectsMalformedBarcodes(String barcode) {
        assertError(barcode, ErrorCode.INVALID_BARCODE_FORMAT);
    }

    @Test
    void rejectsNullBarcode() {
        assertError(null, ErrorCode.INVALID_BARCODE_FORMAT);
    }

    @Test
    void rejectsZeroWeight() {
        assertError("2001234000000", ErrorCode.INVALID_WEIGHT);
    }

    @Test
    void checkDigitAlgorithmMatchesTheSpecExample() {
        assertThat(Gtin.checkDigit("200123401250")).isEqualTo(8);
    }

    private static void assertError(String barcode, ErrorCode expected) {
        assertThatThrownBy(() -> BarcodeParser.parse(barcode))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).code())
                .isEqualTo(expected);
    }
}
