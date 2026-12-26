package chnu.edu.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StaleAssessmentIT {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
        registry.add("scoring.risk-data.latency", () -> "3s");
        registry.add("scoring.cache-ttl", () -> "1m");
    }

    @Test
    @DisplayName("SRS-NFR-REL-06: a risk source slower than 2 s gives the stored assessment marked stale, or 503")
    void slowRiskSource() throws Exception {
        UUID cached = UUID.randomUUID();
        UUID uncached = UUID.randomUUID();
        for (UUID campaignId : new UUID[] {cached, uncached}) {
            jdbc.update("INSERT INTO scoring_profiles (campaign_id, founded_on, annual_revenue_minor, industry_code,"
                    + " region_code, target_return_bp, return_cap_bp, updated_at)"
                    + " VALUES (?, DATE '2018-03-01', 2500000000, '01.11', 'UA-73', 1500, 20000, now())", campaignId);
        }
        jdbc.update("INSERT INTO assessments (campaign_id, score, rating_class, factor_scores, scenarios,"
                + " expected_return_bp, loss_probability_bp, value_at_risk_95_bp, computed_at)"
                + " VALUES (?, 7300, 'B', '{\"war\": 10000}', 10000, 900, 1200, 700, ?)", cached,
                Timestamp.from(Instant.now().minusSeconds(3_600)));

        long started = System.nanoTime();
        ResponseEntity<String> stale = get(cached);
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
        ResponseEntity<String> unavailable = get(uncached);

        assertThat(stale.getStatusCode().value()).isEqualTo(200);
        JsonNode body = new ObjectMapper().readTree(stale.getBody());
        assertThat(body.path("stale").asBoolean()).isTrue();
        assertThat(body.path("score").asInt()).isEqualTo(7_300);
        assertThat(elapsedMillis).isBetween(1_900L, 2_900L);
        assertThat(unavailable.getStatusCode().value()).isEqualTo(503);
    }

    private ResponseEntity<String> get(UUID campaignId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token("investor"));
        return rest.exchange("/api/v1/campaigns/" + campaignId + "/assessment", HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
    }
}
