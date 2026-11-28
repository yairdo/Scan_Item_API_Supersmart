package com.supersmart.scanitem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.supersmart.scanitem.catalog.PriceChangeListener;
import com.supersmart.scanitem.support.IntegrationTestSupport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Price changes made through one pod reach the cache of the other pod (Postgres NOTIFY), and already scanned
 * lines keep the price the shopper saw. Uses Cola in branch 2, which no other test touches.
 */
class PriceUpdateIntegrationTest extends IntegrationTestSupport {

    @BeforeAll
    static void listenersAreUp() {
        await().atMost(Duration.ofSeconds(30)).until(() ->
                podA.context().getBean(PriceChangeListener.class).isListening()
                        && podB.context().getBean(PriceChangeListener.class).isListening());
    }

    @Test
    void newScansOnAnotherPodGetTheUpdatedPriceAndOldLinesKeepTheirPrice() {
        UUID cart = newOpenCart(BRANCH_2);
        HttpResponse<String> before = scan(podB, cart, UUID.randomUUID(), COLA);
        assertThat(json(before).path("line").path("unitPrice").decimalValue()).isEqualByComparingTo("8.50");
        assertThat(podBPrice(COLA)).isEqualByComparingTo("8.50"); // pod B now has 8.50 cached

        HttpResponse<String> update = postJson(podA, "/internal/prices", """
                {"branchId": 2, "posUpdatedAt": "%s", "items": [{"barcode": "%s", "price": 9.10}]}
                """.formatted(Instant.now(), COLA));
        assertThat(update.statusCode()).as(update.body()).isEqualTo(200);
        assertThat(json(update).path("applied").get(0).asText()).isEqualTo(COLA);

        // pod B's cache was invalidated by the notification (TTL is 60s, so this is not expiry)
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(podBPrice(COLA)).isEqualByComparingTo("9.10"));

        HttpResponse<String> after = scan(podB, cart, UUID.randomUUID(), COLA);
        assertThat(after.statusCode()).isEqualTo(200);
        assertThat(json(after).path("line").path("unitPrice").decimalValue()).isEqualByComparingTo("9.10");

        JsonNode lines = getCart(podA, cart).path("lines");
        assertThat(lines).hasSize(2); // a price change opens a new line instead of repricing the scanned unit
        assertThat(lines.get(0).path("unitPrice").decimalValue()).isEqualByComparingTo("8.50");
        assertThat(lines.get(0).path("quantity").asInt()).isEqualTo(1);
        assertThat(lines.get(1).path("unitPrice").decimalValue()).isEqualByComparingTo("9.10");
        assertThat(getCart(podA, cart).path("summary").path("total").decimalValue()).isEqualByComparingTo("17.60");

        HttpResponse<String> stale = postJson(podA, "/internal/prices", """
                {"branchId": 2, "posUpdatedAt": "2026-01-02T00:00:00Z", "items": [{"barcode": "%s", "price": 1.00}]}
                """.formatted(COLA));
        assertThat(stale.statusCode()).isEqualTo(409);
        assertThat(errorCode(stale)).isEqualTo("STALE_PRICE_UPDATE");
        assertThat(podBPrice(COLA)).isEqualByComparingTo("9.10");
    }

    @Test
    void invalidPriceUpdatesAreRejected() {
        HttpResponse<String> negative = postJson(podA, "/internal/prices",
                "{\"branchId\": 1, \"items\": [{\"barcode\": \"" + BAMBA + "\", \"price\": -1}]}");
        HttpResponse<String> fraction = postJson(podA, "/internal/prices",
                "{\"branchId\": 1, \"items\": [{\"barcode\": \"" + BAMBA + "\", \"price\": 5.905}]}");
        HttpResponse<String> noBranch = postJson(podA, "/internal/prices",
                "{\"branchId\": 99, \"items\": [{\"barcode\": \"" + BAMBA + "\", \"price\": 5}]}");
        HttpResponse<String> noProduct = postJson(podA, "/internal/prices",
                "{\"branchId\": 1, \"items\": [{\"barcode\": \"7290009999990\", \"price\": 5}]}");
        HttpResponse<String> noItems = postJson(podA, "/internal/prices", "{\"branchId\": 1, \"items\": []}");

        assertThat(negative.statusCode()).isEqualTo(400);
        assertThat(errorCode(negative)).isEqualTo("INVALID_PRICE");
        assertThat(errorCode(fraction)).isEqualTo("INVALID_PRICE");
        assertThat(noBranch.statusCode()).isEqualTo(404);
        assertThat(errorCode(noBranch)).isEqualTo("BRANCH_NOT_FOUND");
        assertThat(noProduct.statusCode()).isEqualTo(404);
        assertThat(errorCode(noProduct)).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(errorCode(noItems)).isEqualTo("VALIDATION_ERROR");
        assertThat(podBPrice(BAMBA, BRANCH_1)).isEqualByComparingTo("5.90"); // nothing changed
    }

    private static java.math.BigDecimal podBPrice(String barcode) {
        return podBPrice(barcode, BRANCH_2);
    }

    private static java.math.BigDecimal podBPrice(String barcode, long branchId) {
        HttpResponse<String> response = get(podB, "/internal/branches/" + branchId + "/products/" + barcode);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return json(response).path("price").decimalValue();
    }
}
