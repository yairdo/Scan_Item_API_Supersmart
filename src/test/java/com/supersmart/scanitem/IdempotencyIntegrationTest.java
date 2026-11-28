package com.supersmart.scanitem;

import static com.supersmart.scanitem.ConcurrentScanIntegrationTest.runConcurrently;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import com.supersmart.scanitem.scan.CartController;
import com.supersmart.scanitem.support.IntegrationTestSupport;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

class IdempotencyIntegrationTest extends IntegrationTestSupport {

    /** Original and retry arrive at the same moment on DIFFERENT pods: only the database can dedupe them. */
    @RepeatedTest(10)
    void sameKeyAtTheSameTimeOnTwoPodsAddsTheItemOnce() throws Exception {
        UUID cart = newOpenCart(BRANCH_1);
        UUID key = UUID.randomUUID();

        List<HttpResponse<String>> responses = runConcurrently(2, i -> scan(i == 0 ? podA : podB, cart, key, BAMBA));

        assertAppliedOnce(cart, responses);
    }

    /** Several copies on the SAME pod: merged in memory, and still deduped by the database. */
    @RepeatedTest(5)
    void sameKeyManyTimesAtOnceOnOnePodAddsTheItemOnce() throws Exception {
        UUID cart = newOpenCart(BRANCH_1);
        UUID key = UUID.randomUUID();

        List<HttpResponse<String>> responses = runConcurrently(6, i -> scan(i < 3 ? podA : podB, cart, key, MILK));

        assertAppliedOnce(cart, responses);
    }

    @Test
    void retryAfterSuccessReturnsTheIdenticalResponse() {
        UUID cart = newOpenCart(BRANCH_1);
        UUID key = UUID.randomUUID();

        HttpResponse<String> first = scan(podA, cart, key, BAMBA);
        scan(podA, cart, UUID.randomUUID(), BAMBA); // cart changes in between
        HttpResponse<String> retry = scan(podB, cart, key, BAMBA);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(retry.body()).isEqualTo(first.body());
        assertThat(first.headers().firstValue(CartController.REPLAYED_HEADER)).hasValue("false");
        assertThat(retry.headers().firstValue(CartController.REPLAYED_HEADER)).hasValue("true");
        assertThat(totalQuantity(cart)).isEqualTo(2);
    }

    @Test
    void newKeyForTheSameProductIsANewScan() {
        UUID cart = newOpenCart(BRANCH_1);

        scan(podA, cart, UUID.randomUUID(), BAMBA);
        HttpResponse<String> second = scan(podB, cart, UUID.randomUUID(), BAMBA);

        assertThat(json(second).path("line").path("quantity").asInt()).isEqualTo(2);
        assertThat(totalQuantity(cart)).isEqualTo(2);
    }

    @Test
    void sameKeyWithADifferentBarcodeIsRejected() {
        UUID cart = newOpenCart(BRANCH_1);
        UUID key = UUID.randomUUID();
        scan(podA, cart, key, BAMBA);

        HttpResponse<String> reused = scan(podA, cart, key, MILK);

        assertThat(reused.statusCode()).isEqualTo(422);
        assertThat(errorCode(reused)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(totalQuantity(cart)).isEqualTo(1);
    }

    @Test
    void retryOfASuccessfulScanStillSucceedsAfterTheCartWasLocked() {
        UUID cart = newOpenCart(BRANCH_1);
        UUID key = UUID.randomUUID();
        HttpResponse<String> first = scan(podA, cart, key, BAMBA);
        db.update("UPDATE cart SET status = 'CHECKOUT_IN_PROGRESS' WHERE id = ?", cart);

        HttpResponse<String> retry = scan(podB, cart, key, BAMBA);

        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(retry.body()).isEqualTo(first.body());
        assertThat(scan(podB, cart, UUID.randomUUID(), BAMBA).statusCode()).isEqualTo(409); // a NEW scan is rejected
    }

    @Test
    void keysAreScopedPerCart() {
        UUID cartOne = newOpenCart(BRANCH_1);
        UUID cartTwo = newOpenCart(BRANCH_1);
        UUID key = UUID.randomUUID();

        scan(podA, cartOne, key, BAMBA);
        HttpResponse<String> other = scan(podA, cartTwo, key, BAMBA);

        assertThat(other.headers().firstValue(CartController.REPLAYED_HEADER)).hasValue("false");
        assertThat(totalQuantity(cartTwo)).isEqualTo(1);
    }

    private static void assertAppliedOnce(UUID cart, List<HttpResponse<String>> responses) {
        assertThat(responses).allSatisfy(r -> assertThat(r.statusCode()).as(r.body()).isEqualTo(200));
        assertThat(responses).extracting(HttpResponse::body).containsOnly(responses.get(0).body());
        long originals = responses.stream()
                .filter(r -> "false".equals(r.headers().firstValue(CartController.REPLAYED_HEADER).orElse("")))
                .count();
        assertThat(originals).isEqualTo(1);
        assertThat(totalQuantity(cart)).isEqualTo(1);
        assertThat(db.queryForObject("SELECT count(*) FROM idempotency_record WHERE cart_id = ?", Integer.class, cart))
                .isEqualTo(1);
        assertThat(db.queryForObject("SELECT version FROM cart WHERE id = ?", Long.class, cart)).isEqualTo(1);
    }

    private static int totalQuantity(UUID cart) {
        return db.queryForObject("SELECT coalesce(sum(quantity), 0) FROM cart_line WHERE cart_id = ?", Integer.class, cart);
    }
}
