package com.supersmart.scanitem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.net.http.HttpResponse;
import java.time.Duration;

import com.fasterxml.jackson.databind.JsonNode;
import com.supersmart.scanitem.support.IntegrationTestSupport;
import org.junit.jupiter.api.Test;

class HealthIntegrationTest extends IntegrationTestSupport {

    @Test
    void livenessAndReadinessProbesAreUp() {
        for (var pod : new com.supersmart.scanitem.support.TestCluster.Pod[]{podA, podB}) {
            HttpResponse<String> liveness = get(pod, "/actuator/health/liveness");
            HttpResponse<String> readiness = get(pod, "/actuator/health/readiness");

            assertThat(liveness.statusCode()).as(liveness.body()).isEqualTo(200);
            assertThat(json(liveness).path("status").asText()).isEqualTo("UP");
            assertThat(readiness.statusCode()).as(readiness.body()).isEqualTo(200);
            assertThat(json(readiness).path("components").has("db")).isTrue(); // readiness checks the database
            assertThat(json(liveness).path("components").has("db")).isFalse(); // liveness does not
        }
    }

    @Test
    void healthReportsDatabaseAndPriceListener() {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            JsonNode health = json(get(podA, "/actuator/health"));
            assertThat(health.path("status").asText()).isEqualTo("UP");
            assertThat(health.path("components").path("db").path("status").asText()).isEqualTo("UP");
            assertThat(health.path("components").path("priceListener").path("status").asText()).isEqualTo("UP");
        });
    }
}
