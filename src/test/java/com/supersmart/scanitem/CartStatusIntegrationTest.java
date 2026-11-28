package com.supersmart.scanitem;

import static com.supersmart.scanitem.ConcurrentScanIntegrationTest.runConcurrently;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;

import com.supersmart.scanitem.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;

class CartStatusIntegrationTest extends IntegrationTestSupport {

    @Test
    void scanToTheSeededCheckoutInProgressCartIsRejected() {
        HttpResponse<String> response = scan(podA, SEEDED_CHECKOUT_CART, UUID.randomUUID(), BAMBA);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                ct -> assertThat(ct).startsWith("application/problem+json"));
        assertThat(errorCode(response)).isEqualTo("CART_NOT_OPEN");
        assertThat(json(response).path("detail").asText()).contains("CHECKOUT_IN_PROGRESS");
        assertThat(db.queryForObject("SELECT count(*) FROM cart_line WHERE cart_id = ?", Integer.class, SEEDED_CHECKOUT_CART))
                .isZero();
    }

    @Test
    void concurrentScansToALockedCartAreAllRejectedOnBothPods() throws Exception {
        UUID cart = newCart(BRANCH_1, "CHECKOUT_IN_PROGRESS");

        List<HttpResponse<String>> responses = runConcurrently(10, i ->
                scan(i % 2 == 0 ? podA : podB, cart, UUID.randomUUID(), BAMBA));

        assertThat(responses).allSatisfy(r -> {
            assertThat(r.statusCode()).isEqualTo(409);
            assertThat(errorCode(r)).isEqualTo("CART_NOT_OPEN");
        });
        assertThat(db.queryForObject("SELECT count(*) FROM cart_line WHERE cart_id = ?", Integer.class, cart)).isZero();
    }

    @Test
    void paidCartIsRejected() {
        HttpResponse<String> response = scan(podB, newCart(BRANCH_1, "PAID"), UUID.randomUUID(), BAMBA);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(errorCode(response)).isEqualTo("CART_NOT_OPEN");
    }

    @Test
    void unknownCartIsNotFound() {
        HttpResponse<String> response = scan(podA, UUID.randomUUID(), UUID.randomUUID(), BAMBA);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(errorCode(response)).isEqualTo("CART_NOT_FOUND");
    }
}
