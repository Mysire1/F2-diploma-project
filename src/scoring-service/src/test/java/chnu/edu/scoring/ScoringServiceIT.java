package chnu.edu.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterAll;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ScoringServiceIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final KafkaProducer<String, String> PRODUCER = producer();
    private static final String PROFILE = """
            {"foundedOn": "2018-03-01", "annualRevenueMinor": 2500000000, "industryCode": "01.11",
             "regionCode": "%s", "targetReturnBp": 1500, "returnCapBp": 20000}
            """;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
    }

    @AfterAll
    static void closeProducer() {
        PRODUCER.close();
    }

    private ResponseEntity<String> call(HttpMethod method, String path, String role, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(role));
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

    private UUID profiled(String region) {
        UUID campaignId = UUID.randomUUID();
        ResponseEntity<String> saved = call(HttpMethod.PUT, "/api/v1/campaigns/" + campaignId + "/scoring-profile",
                "admin", PROFILE.formatted(region));
        assertThat(saved.getStatusCode().value()).isEqualTo(200);
        return campaignId;
    }

    private void statusChanged(UUID eventId, UUID campaignId, String to, long sharePrice) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", "CampaignStatusChanged");
        envelope.put("aggregateId", campaignId);
        envelope.put("payload", Map.of("campaignId", campaignId, "from", "DRAFT", "to", to,
                "actorId", UUID.randomUUID(), "title", "Пшениця 2027", "sharePriceMinor", sharePrice));
        try {
            PRODUCER.send(new ProducerRecord<>("campaign.events", campaignId.toString(),
                    JSON.writeValueAsString(envelope))).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("SRS-FUN-06, SRS-FUN-07: the assessment returns the rating, factor scores and simulation results")
    void assessment() throws Exception {
        UUID safe = profiled("UA-77");
        UUID frontline = profiled("UA-65");

        ResponseEntity<String> first = call(HttpMethod.GET, "/api/v1/campaigns/" + safe + "/assessment", "investor",
                null);
        ResponseEntity<String> again = call(HttpMethod.GET, "/api/v1/campaigns/" + safe + "/assessment", "issuer",
                null);
        JsonNode risky = JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns/" + frontline + "/assessment",
                "admin", null).getBody());

        assertThat(first.getStatusCode().value()).isEqualTo(200);
        JsonNode body = JSON.readTree(first.getBody());
        assertThat(body.path("factors")).hasSize(5);
        assertThat(body.path("factors").get(4).path("name").asString()).isEqualTo("war");
        assertThat(body.path("factors").get(4).path("weightBp").asInt()).isEqualTo(3_500);
        assertThat(body.path("simulation").path("scenarios").asInt()).isEqualTo(10_000);
        assertThat(body.path("stale").asBoolean()).isFalse();
        assertThat(JSON.readTree(again.getBody())).isEqualTo(body);
        assertThat(body.path("regionRisk").path("regionCode").asString()).isEqualTo("UA-77");
        assertThat(body.path("regionRisk").path("distanceToCombatZoneKm").asInt()).isEqualTo(600);
        assertThat(risky.path("regionRisk").path("distanceToCombatZoneKm").asInt()).isEqualTo(10);
        assertThat(risky.path("regionRisk").path("minedAreaShareBp").asInt()).isEqualTo(3_000);
        assertThat(risky.path("score").asInt()).isLessThan(body.path("score").asInt());
        assertThat(risky.path("simulation").path("lossProbabilityBp").asInt())
                .isGreaterThan(body.path("simulation").path("lossProbabilityBp").asInt());
    }

    @Test
    @DisplayName("A new scoring profile replaces the stored assessment")
    void profileUpdateRecomputes() throws Exception {
        UUID campaignId = profiled("UA-77");
        int before = JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns/" + campaignId + "/assessment",
                "investor", null).getBody()).path("score").asInt();

        call(HttpMethod.PUT, "/api/v1/campaigns/" + campaignId + "/scoring-profile", "admin",
                PROFILE.formatted("UA-63"));
        int after = JSON.readTree(call(HttpMethod.GET, "/api/v1/campaigns/" + campaignId + "/assessment",
                "investor", null).getBody()).path("score").asInt();

        assertThat(after).isLessThan(before);
    }

    @Test
    @DisplayName("2.4.3, SRS-NFR-SEC-02: roles, validation and unknown campaigns")
    void rejections() {
        UUID campaignId = UUID.randomUUID();
        String path = "/api/v1/campaigns/" + campaignId + "/scoring-profile";

        assertThat(call(HttpMethod.PUT, path, "investor", PROFILE.formatted("UA-77")).getStatusCode().value())
                .isEqualTo(403);
        assertThat(call(HttpMethod.PUT, path, "admin", PROFILE.formatted("Kyiv")).getStatusCode().value())
                .isEqualTo(400);
        assertThat(call(HttpMethod.PUT, path, "admin", "{\"foundedOn\": \"2018-03-01\"}").getStatusCode().value())
                .isEqualTo(400);
        assertThat(call(HttpMethod.GET, "/api/v1/campaigns/" + campaignId + "/assessment", "investor", null)
                .getStatusCode().value()).isEqualTo(404);
        assertThat(call(HttpMethod.GET, "/api/v1/campaigns/not-a-uuid/assessment", "investor", null)
                .getStatusCode().value()).isEqualTo(400);
        assertThat(call(HttpMethod.GET, "/internal/v1/assessments", "investor", null).getStatusCode().value())
                .isEqualTo(403);
        assertThat(rest.getForEntity("/api/v1/campaigns/" + campaignId + "/assessment", String.class)
                .getStatusCode().value()).isEqualTo(401);
    }

    @Test
    @DisplayName("Unknown region data gives 503 with Retry-After when there is no stored assessment")
    void riskDataUnavailable() {
        UUID campaignId = profiled("UA-99");

        ResponseEntity<String> response = call(HttpMethod.GET, "/api/v1/campaigns/" + campaignId + "/assessment",
                "investor", null);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("5");
    }

    @Test
    @DisplayName("SRS-NFR-REL-02: campaign events build the list of fundraising offers; duplicates are ignored")
    void fundraisingOffers() throws Exception {
        UUID listed = profiled("UA-77");
        UUID closed = profiled("UA-46");
        UUID event = UUID.randomUUID();
        statusChanged(event, listed, "FUNDRAISING", 50_000);
        statusChanged(event, listed, "CANCELLED", 50_000);
        statusChanged(UUID.randomUUID(), closed, "FUNDRAISING", 25_000);
        statusChanged(UUID.randomUUID(), closed, "ESCROW", 25_000);

        await(() -> "ESCROW".equals(status(closed)) && "FUNDRAISING".equals(status(listed)));
        JsonNode offers = JSON.readTree(call(HttpMethod.GET, "/internal/v1/assessments", "service", null).getBody());

        List<String> ids = offers.path("items").findValuesAsString("campaignId");
        assertThat(ids).contains(listed.toString()).doesNotContain(closed.toString());
        JsonNode offer = offers.path("items").get(ids.indexOf(listed.toString()));
        assertThat(offer.path("sharePriceMinor").asLong()).isEqualTo(50_000);
        assertThat(offer.path("title").asString()).isEqualTo("Пшениця 2027");
    }

    private String status(UUID campaignId) {
        List<String> statuses = jdbc.queryForList("SELECT status FROM campaigns WHERE campaign_id = ?",
                String.class, campaignId);
        return statuses.isEmpty() ? null : statuses.get(0);
    }

    private static void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition").isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    private static KafkaProducer<String, String> producer() {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, TestSupport.KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        return new KafkaProducer<>(props);
    }
}
