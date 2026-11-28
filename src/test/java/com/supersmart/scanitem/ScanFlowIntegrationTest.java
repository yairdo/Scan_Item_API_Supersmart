package com.supersmart.scanitem;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.supersmart.scanitem.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** End-to-end behaviour of a single scan: pricing, weighted labels, promotions, response shape and errors. */
class ScanFlowIntegrationTest extends IntegrationTestSupport {

    @Test
    void weightedLabelIsPricedByWeightAndEachLabelIsItsOwnLine() {
        UUID cart = newOpenCart(BRANCH_1);

        HttpResponse<String> first = scan(podA, cart, UUID.randomUUID(), TOMATOES_1250G);
        HttpResponse<String> second = scan(podA, cart, UUID.randomUUID(), TOMATOES_1250G);

        assertThat(first.statusCode()).as(first.body()).isEqualTo(200);
        JsonNode line = json(first).path("line");
        assertThat(line.path("barcode").asText()).isEqualTo(TOMATOES_1250G);
        assertThat(line.path("name").asText()).isEqualTo("Tomatoes");
        assertThat(line.path("type").asText()).isEqualTo("WEIGHTED");
        assertThat(line.path("weightKg").decimalValue()).isEqualByComparingTo("1.250");
        assertThat(line.has("quantity")).isFalse();
        assertThat(line.path("unitPrice").decimalValue()).isEqualByComparingTo("7.90");
        assertThat(line.path("priceUnit").asText()).isEqualTo("PER_KG");
        assertThat(line.path("lineTotal").decimalValue()).isEqualByComparingTo("9.88"); // 9.875 rounded HALF_UP
        assertThat(first.body()).contains("\"unitPrice\":7.90"); // money keeps 2 decimals in JSON

        assertThat(json(second).path("line").path("lineId").asLong()).isNotEqualTo(line.path("lineId").asLong());
        assertThat(json(second).path("cart").path("subtotal").decimalValue()).isEqualByComparingTo("19.76");
    }

    @Test
    void unitProductRepeatScanIncrementsTheSameLine() {
        UUID cart = newOpenCart(BRANCH_1);

        HttpResponse<String> first = scan(podA, cart, UUID.randomUUID(), COLA);
        HttpResponse<String> second = scan(podA, cart, UUID.randomUUID(), COLA);

        JsonNode line = json(second).path("line");
        assertThat(line.path("lineId").asLong()).isEqualTo(json(first).path("line").path("lineId").asLong());
        assertThat(line.path("quantity").asInt()).isEqualTo(2);
        assertThat(line.path("lineTotal").decimalValue()).isEqualByComparingTo("15.80");
        // the expired "2 Cola for 12" promotion does not apply
        assertThat(json(second).path("cart").path("promotions")).isEmpty();
        assertThat(json(second).path("cart").path("total").decimalValue()).isEqualByComparingTo("15.80");
    }

    @Test
    void conflictingPromotionsPickTheBestForTheShopperWithoutStacking() {
        UUID cart = newOpenCart(BRANCH_1);
        scan(podA, cart, UUID.randomUUID(), MILK);
        scan(podA, cart, UUID.randomUUID(), MILK);
        HttpResponse<String> third = scan(podA, cart, UUID.randomUUID(), MILK);

        JsonNode summary = json(third).path("cart");
        assertThat(summary.path("subtotal").decimalValue()).isEqualByComparingTo("18.60");
        // 2 milk in the bundle (save 2.40), the 3rd gets 10% dairy (save 0.62)
        JsonNode promotions = summary.path("promotions");
        assertThat(promotions).hasSize(2);
        assertThat(promotions.get(0).path("name").asText()).isEqualTo("10% off dairy");
        assertThat(promotions.get(0).path("savings").decimalValue()).isEqualByComparingTo("0.62");
        assertThat(promotions.get(1).path("name").asText()).isEqualTo("2 Milk for 10 ILS");
        assertThat(promotions.get(1).path("savings").decimalValue()).isEqualByComparingTo("2.40");
        assertThat(summary.path("totalDiscount").decimalValue()).isEqualByComparingTo("3.02");
        assertThat(summary.path("total").decimalValue()).isEqualByComparingTo("15.58");
        assertThat(summary.path("currency").asText()).isEqualTo("ILS");
    }

    @Test
    void categoryPercentAppliesToWeighedItems() {
        UUID cart = newOpenCart(BRANCH_1);

        JsonNode summary = json(scan(podA, cart, UUID.randomUUID(), CHEESE_350G)).path("cart");

        assertThat(summary.path("subtotal").decimalValue()).isEqualByComparingTo("20.97"); // 59.90 x 0.350 = 20.965
        assertThat(summary.path("totalDiscount").decimalValue()).isEqualByComparingTo("2.10"); // 10% = 2.0970
    }

    @Test
    void pricesAndPromotionsArePerBranch() {
        UUID cart = newOpenCart(BRANCH_2);

        JsonNode response = json(scan(podB, cart, UUID.randomUUID(), TOMATOES_1250G));

        assertThat(response.path("line").path("unitPrice").decimalValue()).isEqualByComparingTo("8.90");
        assertThat(response.path("line").path("lineTotal").decimalValue()).isEqualByComparingTo("11.13"); // 11.125
        // branch 2 has "15% off produce" (branch 1 does not)
        assertThat(response.path("cart").path("promotions").get(0).path("name").asText()).isEqualTo("15% off produce");
        assertThat(response.path("cart").path("totalDiscount").decimalValue()).isEqualByComparingTo("1.67");
    }

    @Test
    void getCartShowsLinesAndTotals() {
        UUID cart = newOpenCart(BRANCH_1);
        scan(podA, cart, UUID.randomUUID(), BAMBA);
        scan(podA, cart, UUID.randomUUID(), TOMATOES_1250G);

        JsonNode view = getCart(podB, cart);

        assertThat(view.path("cartId").asText()).isEqualTo(cart.toString());
        assertThat(view.path("lines")).hasSize(2);
        assertThat(view.path("cartVersion").asLong()).isEqualTo(2);
        assertThat(view.path("summary").path("status").asText()).isEqualTo("OPEN");
        assertThat(view.path("summary").path("total").decimalValue()).isEqualByComparingTo("15.78");
    }

    @ParameterizedTest(name = "{0} -> {1} {2}")
    @CsvSource({
            "2001234012509, 400, INVALID_BARCODE_CHECKSUM",
            "72900010000ab, 400, INVALID_BARCODE_FORMAT",
            "12345,         400, INVALID_BARCODE_FORMAT",
            "2001234000000, 400, INVALID_WEIGHT",
            "7290009999990, 404, PRODUCT_NOT_FOUND",
            "2009999005001, 404, PRODUCT_NOT_FOUND",
            "7290001000076, 422, PRODUCT_TYPE_MISMATCH",
    })
    void barcodeErrors(String barcode, int status, String code) {
        UUID cart = newOpenCart(BRANCH_1);

        HttpResponse<String> response = scan(podA, cart, UUID.randomUUID(), barcode);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(errorCode(response)).isEqualTo(code);
        assertThat(json(response).path("traceId").asText()).isNotBlank();
        assertThat(db.queryForObject("SELECT count(*) FROM cart_line WHERE cart_id = ?", Integer.class, cart)).isZero();
    }

    @Test
    void productNotSoldInTheBranch() {
        HttpResponse<String> response = scan(podA, newOpenCart(BRANCH_2), UUID.randomUUID(), HUMMUS);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(errorCode(response)).isEqualTo("PRODUCT_NOT_SOLD_IN_BRANCH");
    }

    @Test
    void requestErrors() {
        UUID cart = newOpenCart(BRANCH_1);
        String body = "{\"barcode\": \"" + BAMBA + "\"}";

        assertError(scanRaw(podA, cart.toString(), null, body), 400, "MISSING_IDEMPOTENCY_KEY");
        assertError(scanRaw(podA, cart.toString(), "not-a-uuid", body), 400, "INVALID_IDEMPOTENCY_KEY");
        assertError(scanRaw(podA, "not-a-uuid", UUID.randomUUID().toString(), body), 400, "INVALID_CART_ID");
        assertError(scanRaw(podA, cart.toString(), UUID.randomUUID().toString(), "{\"barcode\": "), 400, "MALFORMED_JSON");
        assertError(scanRaw(podA, cart.toString(), UUID.randomUUID().toString(), "{}"), 400, "VALIDATION_ERROR");
        assertError(get(podA, "/carts/" + UUID.randomUUID()), 404, "CART_NOT_FOUND");
    }

    private static void assertError(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
        assertThat(errorCode(response)).isEqualTo(code);
    }
}
