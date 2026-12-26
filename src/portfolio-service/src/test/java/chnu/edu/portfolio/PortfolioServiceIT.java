package chnu.edu.portfolio;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PortfolioServiceIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String OFFERS = """
            {"items": [
              {"campaignId": "00000000-0000-0000-0000-000000000001", "title": "Пшениця", "sharePriceMinor": 50000,
               "score": 9000, "ratingClass": "A", "expectedReturnBp": 1200, "lossProbabilityBp": 300},
              {"campaignId": "00000000-0000-0000-0000-000000000002", "title": "Пекарня", "sharePriceMinor": 10000,
               "score": 7000, "ratingClass": "B", "expectedReturnBp": 1500, "lossProbabilityBp": 900},
              {"campaignId": "00000000-0000-0000-0000-000000000003", "title": "Ферма", "sharePriceMinor": 10000,
               "score": 4500, "ratingClass": "C", "expectedReturnBp": 2000, "lossProbabilityBp": 2500}
            ]}
            """;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private CircuitBreaker scoringCircuitBreaker;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
    }

    @BeforeEach
    void resetScoring() {
        TestSupport.SCORING.resetAll();
        scoringCircuitBreaker.reset();
        TestSupport.SCORING.stubFor(post(urlEqualTo("/token")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("{\"access_token\": \"service-token\", \"token_type\": \"Bearer\", \"expires_in\": 300}")));
    }

    private static void scoringReturns(String body) {
        TestSupport.SCORING.stubFor(get(urlEqualTo("/internal/v1/assessments"))
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody(body)));
    }

    private ResponseEntity<String> call(HttpMethod method, String path, UUID investor, String role, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(role, investor, TestSupport.AUDIENCE));
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
        Map<String, List<String>> responseHeaders = new HashMap<>();
        response.getHeaders().forEach(responseHeaders::put);
        OpenApiContract.assertResponseMatches(Request.Method.valueOf(method.name()), path,
                response.getStatusCode().value(), response.getHeaders().getContentType() == null ? null
                        : response.getHeaders().getContentType().toString(), response.getBody(), responseHeaders);
        return response;
    }

    private void answer(UUID investor, String answers) {
        assertThat(call(HttpMethod.PUT, "/api/v1/risk-profile", investor, "investor",
                "{\"answers\": " + answers + "}").getStatusCode().value()).isEqualTo(200);
    }

    @Test
    @DisplayName("SRS-FUN-08: the questionnaire defines and stores the risk profile of the investor")
    void riskProfile() throws Exception {
        UUID investor = UUID.randomUUID();

        JsonNode questionnaire = JSON.readTree(call(HttpMethod.GET, "/api/v1/risk-questionnaire", investor,
                "investor", null).getBody());
        ResponseEntity<String> missing = call(HttpMethod.GET, "/api/v1/risk-profile", investor, "investor", null);
        ResponseEntity<String> saved = call(HttpMethod.PUT, "/api/v1/risk-profile", investor, "investor",
                "{\"answers\": [2, 2, 2, 2, 1]}");
        answer(investor, "[3, 3, 3, 2, 2]");
        JsonNode stored = JSON.readTree(call(HttpMethod.GET, "/api/v1/risk-profile", investor, "investor", null)
                .getBody());

        assertThat(questionnaire.path("questions")).hasSize(5);
        assertThat(missing.getStatusCode().value()).isEqualTo(404);
        assertThat(JSON.readTree(saved.getBody()).path("profile").asString()).isEqualTo("MODERATE");
        assertThat(stored.path("profile").asString()).isEqualTo("AGGRESSIVE");
        assertThat(stored.path("score").asInt()).isEqualTo(13);
    }

    @Test
    @DisplayName("SRS-FUN-09: the proposal splits the amount among campaigns allowed by the profile")
    void proposal() throws Exception {
        scoringReturns(OFFERS);
        UUID conservative = UUID.randomUUID();
        UUID moderate = UUID.randomUUID();
        answer(conservative, "[1, 1, 1, 1, 1]");
        answer(moderate, "[2, 2, 2, 2, 2]");

        JsonNode safe = JSON.readTree(call(HttpMethod.POST, "/api/v1/portfolio-proposals", conservative,
                "investor", "{\"amountMinor\": 1000000}").getBody());
        JsonNode balanced = JSON.readTree(call(HttpMethod.POST, "/api/v1/portfolio-proposals", moderate,
                "investor", "{\"amountMinor\": 1000000}").getBody());

        assertThat(safe.path("profile").asString()).isEqualTo("CONSERVATIVE");
        assertThat(safe.path("allocations")).hasSize(1);
        assertThat(safe.path("allocations").get(0).path("amountMinor").asLong()).isEqualTo(1_000_000);
        assertThat(balanced.path("allocations").findValuesAsString("ratingClass")).containsExactly("A", "B");
        assertThat(balanced.path("allocatedMinor").asLong()).isEqualTo(1_000_000);
        TestSupport.SCORING.verify(getRequestedFor(urlEqualTo("/internal/v1/assessments"))
                .withHeader("Authorization", equalTo("Bearer service-token")));
    }

    @Test
    @DisplayName("Proposal without a risk profile is 422; validation and roles are enforced")
    void rejections() {
        UUID investor = UUID.randomUUID();

        assertThat(call(HttpMethod.POST, "/api/v1/portfolio-proposals", investor, "investor",
                "{\"amountMinor\": 1000000}").getStatusCode().value()).isEqualTo(422);
        assertThat(call(HttpMethod.POST, "/api/v1/portfolio-proposals", investor, "investor",
                "{\"amountMinor\": 99999}").getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.PUT, "/api/v1/risk-profile", investor, "investor",
                "{\"answers\": [1, 2, 3]}").getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.PUT, "/api/v1/risk-profile", investor, "investor",
                "{\"answers\": [1, 2, 3, 4, 1]}").getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, "/api/v1/risk-questionnaire", investor, "issuer", null)
                .getStatusCode().value()).isEqualTo(403);
        assertThat(rest.getForEntity("/api/v1/risk-questionnaire", String.class).getStatusCode().value())
                .isEqualTo(401);
    }

    @Test
    @DisplayName("SRS-NFR-REL-06: Scoring slower than 2 s or failing gives 503; the circuit breaker opens")
    void scoringUnavailable() {
        UUID investor = UUID.randomUUID();
        answer(investor, "[2, 2, 2, 2, 2]");
        TestSupport.SCORING.stubFor(get(urlEqualTo("/internal/v1/assessments"))
                .willReturn(aResponse().withFixedDelay(3_000).withBody(OFFERS)));

        long started = System.nanoTime();
        ResponseEntity<String> slow = call(HttpMethod.POST, "/api/v1/portfolio-proposals", investor, "investor",
                "{\"amountMinor\": 1000000}");
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        assertThat(slow.getStatusCode().value()).isEqualTo(503);
        assertThat(elapsedMillis).isLessThan(2_900);

        TestSupport.SCORING.stubFor(get(urlEqualTo("/internal/v1/assessments"))
                .willReturn(aResponse().withStatus(500)));
        for (int i = 0; i < 20; i++) {
            call(HttpMethod.POST, "/api/v1/portfolio-proposals", investor, "investor", "{\"amountMinor\": 1000000}");
        }
        int before = TestSupport.SCORING.findAll(getRequestedFor(urlEqualTo("/internal/v1/assessments"))).size();
        ResponseEntity<String> open = call(HttpMethod.POST, "/api/v1/portfolio-proposals", investor, "investor",
                "{\"amountMinor\": 1000000}");

        assertThat(scoringCircuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(open.getStatusCode().value()).isEqualTo(503);
        assertThat(TestSupport.SCORING.findAll(getRequestedFor(urlEqualTo("/internal/v1/assessments")))).hasSize(
                before);
        assertThat(open.getHeaders().getFirst("Retry-After")).matches("\\d+");
        assertThat(TestSupport.SCORING.findAll(getRequestedFor(urlEqualTo("/internal/v1/assessments"))
                .withHeader("Authorization", matching("Bearer .+")))).isNotEmpty();
    }
}
