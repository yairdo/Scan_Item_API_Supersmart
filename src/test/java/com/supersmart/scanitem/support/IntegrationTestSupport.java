package com.supersmart.scanitem.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.jdbc.core.JdbcTemplate;

/** Real HTTP against the two pods of {@link TestCluster}. Each test creates its own cart, so tests are independent. */
public abstract class IntegrationTestSupport {

    protected static final long BRANCH_1 = 1;
    protected static final long BRANCH_2 = 2;

    protected static final String BAMBA = "7290001000014";
    protected static final String MILK = "7290001000021";
    protected static final String COLA = "7290001000045";
    protected static final String HUMMUS = "7290001000052";
    protected static final String TOMATOES_PLAIN = "7290001000076";
    protected static final String TOMATOES_1250G = "2001234012508";
    protected static final String CHEESE_350G = "2004567003502";

    protected static final UUID SEEDED_CHECKOUT_CART = UUID.fromString("22222222-2222-2222-2222-222222222222");

    /** Parses decimals as BigDecimal so amounts can be compared exactly. */
    protected static final ObjectMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    protected static TestCluster cluster;
    protected static TestCluster.Pod podA;
    protected static TestCluster.Pod podB;
    protected static JdbcTemplate db;

    @BeforeAll
    static void startCluster() {
        cluster = TestCluster.get();
        podA = cluster.podA;
        podB = cluster.podB;
        db = cluster.jdbc;
    }

    protected static UUID newCart(long branchId, String status) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO cart (id, branch_id, status) VALUES (?, ?, ?)", id, branchId, status);
        return id;
    }

    protected static UUID newOpenCart(long branchId) {
        return newCart(branchId, "OPEN");
    }

    protected static HttpResponse<String> scan(TestCluster.Pod pod, UUID cartId, UUID key, String barcode) {
        return scanRaw(pod, cartId.toString(), key == null ? null : key.toString(),
                "{\"barcode\": \"" + barcode + "\"}");
    }

    protected static HttpResponse<String> scanRaw(TestCluster.Pod pod, String cartId, String key, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(pod.baseUrl() + "/carts/" + cartId + "/items"))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return send(request.build());
    }

    protected static HttpResponse<String> postJson(TestCluster.Pod pod, String path, String body) {
        return send(HttpRequest.newBuilder(URI.create(pod.baseUrl() + path))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build());
    }

    protected static HttpResponse<String> get(TestCluster.Pod pod, String path) {
        return send(HttpRequest.newBuilder(URI.create(pod.baseUrl() + path)).timeout(Duration.ofSeconds(60)).GET().build());
    }

    protected static JsonNode getCart(TestCluster.Pod pod, UUID cartId) {
        HttpResponse<String> response = get(pod, "/carts/" + cartId);
        if (response.statusCode() != 200) {
            throw new AssertionError("GET cart failed: " + response.statusCode() + " " + response.body());
        }
        return json(response);
    }

    protected static JsonNode json(HttpResponse<String> response) {
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    protected static String errorCode(HttpResponse<String> response) {
        return json(response).path("code").asText();
    }

    private static HttpResponse<String> send(HttpRequest request) {
        try {
            return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
