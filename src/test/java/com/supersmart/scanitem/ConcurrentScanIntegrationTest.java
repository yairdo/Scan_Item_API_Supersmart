package com.supersmart.scanitem;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.supersmart.scanitem.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;

/**
 * Concurrent scans of the same cart, spread over two app instances. A start latch releases all requests at once,
 * so they really overlap (no sleeps, no luck). Assertions read the database, not only the responses.
 */
class ConcurrentScanIntegrationTest extends IntegrationTestSupport {

    private static final int SCANS = 20;

    @Test
    void twentyConcurrentScansOfTheSameUnitProductSumToTwenty() throws Exception {
        UUID cart = newOpenCart(BRANCH_1);

        List<HttpResponse<String>> responses = runConcurrently(SCANS, i ->
                scan(i % 2 == 0 ? podA : podB, cart, UUID.randomUUID(), BAMBA));

        assertThat(responses).allSatisfy(r -> assertThat(r.statusCode()).as(r.body()).isEqualTo(200));

        Map<String, Object> line = db.queryForMap(
                "SELECT count(*) AS lines, sum(quantity) AS qty, sum(line_total_agorot) AS total FROM cart_line WHERE cart_id = ?",
                cart);
        assertThat(((Number) line.get("lines")).intValue()).isEqualTo(1);
        assertThat(((Number) line.get("qty")).intValue()).isEqualTo(SCANS);
        assertThat(((Number) line.get("total")).longValue()).isEqualTo(20 * 590L);

        JsonNode summary = getCart(podA, cart).path("summary");
        assertThat(summary.path("subtotal").decimalValue()).isEqualByComparingTo("118.00");
        // 3 Bamba for 12: 6 bundles (18 units) + 2 at 5.90 = 72.00 + 11.80
        assertThat(summary.path("totalDiscount").decimalValue()).isEqualByComparingTo("34.20");
        assertThat(summary.path("total").decimalValue()).isEqualByComparingTo("83.80");

        // every scan bumped the version exactly once: no lost update
        long version = db.queryForObject("SELECT version FROM cart WHERE id = ?", Long.class, cart);
        assertThat(version).isEqualTo(SCANS);
        // and each response reports a distinct version (each saw the previous scan's committed state)
        assertThat(responses.stream().map(r -> json(r).path("cartVersion").asLong()).distinct().count()).isEqualTo(SCANS);
    }

    @Test
    void twentyConcurrentWeightedScansCreateTwentyLines() throws Exception {
        UUID cart = newOpenCart(BRANCH_1);

        List<HttpResponse<String>> responses = runConcurrently(SCANS, i ->
                scan(i % 2 == 0 ? podA : podB, cart, UUID.randomUUID(), TOMATOES_1250G));

        assertThat(responses).allSatisfy(r -> assertThat(r.statusCode()).as(r.body()).isEqualTo(200));
        assertThat(db.queryForObject("SELECT count(*) FROM cart_line WHERE cart_id = ?", Integer.class, cart)).isEqualTo(SCANS);
        assertThat(getCart(podB, cart).path("summary").path("subtotal").decimalValue())
                .isEqualByComparingTo("197.60"); // 20 x 9.88
    }

    @Test
    void concurrentScansOfDifferentProductsDoNotLoseUpdates() throws Exception {
        UUID cart = newOpenCart(BRANCH_1);
        String[] products = {BAMBA, MILK, COLA, HUMMUS};

        List<HttpResponse<String>> responses = runConcurrently(SCANS, i ->
                scan(i % 2 == 0 ? podA : podB, cart, UUID.randomUUID(), products[i % products.length]));

        assertThat(responses).allSatisfy(r -> assertThat(r.statusCode()).as(r.body()).isEqualTo(200));
        List<Integer> quantities = db.queryForList(
                "SELECT quantity FROM cart_line WHERE cart_id = ? ORDER BY product_id", Integer.class, cart);
        assertThat(quantities).containsExactly(5, 5, 5, 5);
    }

    interface Scan {
        HttpResponse<String> run(int index) throws Exception;
    }

    static List<HttpResponse<String>> runConcurrently(int count, Scan scan) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(count);
        try {
            CountDownLatch ready = new CountDownLatch(count);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<HttpResponse<String>>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                int index = i;
                Callable<HttpResponse<String>> task = () -> {
                    ready.countDown();
                    start.await();
                    return scan.run(index);
                };
                futures.add(pool.submit(task));
            }
            assertThat(ready.await(30, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<HttpResponse<String>> responses = new ArrayList<>();
            for (Future<HttpResponse<String>> future : futures) {
                responses.add(future.get(120, TimeUnit.SECONDS));
            }
            return responses;
        } finally {
            pool.shutdownNow();
        }
    }

}
