package chnu.edu.distribution;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DistributionServiceIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final KafkaProducer<String, String> PRODUCER = producer();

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

    @BeforeEach
    void stubs() {
        TestSupport.STUBS.resetAll();
        TestSupport.STUBS.stubFor(post(urlEqualTo("/token")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("{\"access_token\": \"service-token\", \"token_type\": \"Bearer\", \"expires_in\": 300}")));
        TestSupport.STUBS.stubFor(post(urlEqualTo("/payouts")).withHeader("X-Api-Key", equalTo("test-psp-key"))
                .willReturn(aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                        .withBody("{\"status\": \"PAID\"}")));
    }

    private record Campaign(UUID id, UUID issuer) {
    }

    private Campaign campaign(String status) throws Exception {
        Campaign campaign = new Campaign(UUID.randomUUID(), UUID.randomUUID());
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", UUID.randomUUID());
        envelope.put("eventType", "CampaignStatusChanged");
        envelope.put("payload", Map.of("campaignId", campaign.id(), "from", "SALES", "to", status,
                "issuerUserId", campaign.issuer(), "actorId", UUID.randomUUID()));
        PRODUCER.send(new ProducerRecord<>("campaign.events", campaign.id().toString(),
                JSON.writeValueAsString(envelope))).get();
        await(() -> jdbc.queryForObject("SELECT COUNT(*) FROM campaigns WHERE campaign_id = ? AND status = ?",
                Long.class, campaign.id(), status) == 1);
        return campaign;
    }

    private void ledgerHolders(UUID campaignId, Map<UUID, Long> holders) throws Exception {
        List<Map<String, Object>> items = holders.entrySet().stream()
                .map(e -> Map.<String, Object>of("holderId", e.getKey(), "shares", e.getValue())).toList();
        TestSupport.STUBS.stubFor(get(urlPathEqualTo("/internal/v1/instruments/" + campaignId + "/holders"))
                .withHeader("Authorization", equalTo("Bearer service-token"))
                .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody(JSON.writeValueAsString(
                        Map.of("instrumentId", campaignId, "asOf", "2027-07-01T00:00:00Z", "holders", items)))));
    }

    private ResponseEntity<String> call(HttpMethod method, String path, UUID user, String role, String key,
                                        String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(role, user, TestSupport.AUDIENCE));
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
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

    private ResponseEntity<String> distribute(Campaign campaign, UUID user, String role, String key, long amount,
                                              LocalDate recordDate) {
        return call(HttpMethod.POST, "/api/v1/campaigns/" + campaign.id() + "/distributions", user, role, key,
                "{\"amountMinor\": " + amount + ", \"recordDate\": \"" + recordDate + "\"}");
    }

    private JsonNode awaitStatus(UUID distributionId, UUID user, String status) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        JsonNode current;
        do {
            current = JSON.readTree(call(HttpMethod.GET, "/api/v1/distributions/" + distributionId, user, "issuer",
                    null, null).getBody());
            if (status.equals(current.path("status").asString())) {
                return current;
            }
            Thread.sleep(100);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Distribution did not reach " + status + ": " + current);
    }

    @Test
    @DisplayName("SRS-FUN-17, SRS-FUN-18: 100,00 грн among three equal holders is paid as 33,34 + 33,33 + 33,33")
    void distribution() throws Exception {
        Campaign campaign = campaign("DISTRIBUTION");
        UUID a = new UUID(0, 1);
        UUID b = new UUID(0, 2);
        UUID c = new UUID(0, 3);
        ledgerHolders(campaign.id(), Map.of(a, 5L, b, 5L, c, 5L));

        ResponseEntity<String> created = distribute(campaign, campaign.issuer(), "issuer", "distribution-key-0001",
                10_000, LocalDate.now(ZoneOffset.UTC).minusDays(1));
        ResponseEntity<String> repeated = distribute(campaign, campaign.issuer(), "issuer", "distribution-key-0001",
                10_000, LocalDate.now(ZoneOffset.UTC).minusDays(1));

        assertThat(created.getStatusCode().value()).isEqualTo(202);
        UUID id = UUID.fromString(JSON.readTree(created.getBody()).path("id").asString());
        assertThat(JSON.readTree(repeated.getBody()).path("id").asString()).isEqualTo(id.toString());
        JsonNode done = awaitStatus(id, campaign.issuer(), "COMPLETED");
        assertThat(done.path("paidMinor").asLong()).isEqualTo(10_000);
        assertThat(done.path("holders").asInt()).isEqualTo(3);
        assertThat(done.path("totalShares").asLong()).isEqualTo(15);
        assertThat(jdbc.queryForList("SELECT amount_minor FROM payouts WHERE distribution_id = ? ORDER BY holder_id",
                Long.class, id)).containsExactly(3_334L, 3_333L, 3_333L);
        TestSupport.STUBS.verify(3, postRequestedFor(urlEqualTo("/payouts")));
        TestSupport.STUBS.verify(1, postRequestedFor(urlEqualTo("/payouts"))
                .withRequestBody(matchingJsonPath("$.payoutRef", equalTo(id + ":" + a)))
                .withRequestBody(matchingJsonPath("$.amountMinor", equalTo("3334"))));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM distribution_outbox WHERE event_type = 'PayoutPaid'"
                + " AND aggregate_id = ?", Long.class, id)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM distribution_outbox"
                + " WHERE event_type = 'DistributionCompleted' AND aggregate_id = ?", Long.class, id)).isEqualTo(1);
    }

    @Test
    @DisplayName("A failing payment provider delays payouts; after recovery each holder is paid once")
    void providerRecovers() throws Exception {
        Campaign campaign = campaign("DISTRIBUTION");
        ledgerHolders(campaign.id(), Map.of(new UUID(0, 4), 1L, new UUID(0, 5), 3L));
        TestSupport.STUBS.stubFor(post(urlEqualTo("/payouts")).willReturn(aResponse().withStatus(503)));

        UUID id = UUID.fromString(JSON.readTree(distribute(campaign, campaign.issuer(), "issuer",
                "distribution-key-0002", 1_000, LocalDate.now(ZoneOffset.UTC)).getBody()).path("id").asString());
        awaitStatus(id, campaign.issuer(), "PAYING");
        Thread.sleep(600);
        stubs();
        JsonNode done = awaitStatus(id, campaign.issuer(), "COMPLETED");

        assertThat(done.path("paidMinor").asLong()).isEqualTo(1_000);
        assertThat(jdbc.queryForList("SELECT amount_minor FROM payouts WHERE distribution_id = ? ORDER BY holder_id",
                Long.class, id)).containsExactly(250L, 750L);
    }

    @Test
    @DisplayName("Ownership, campaign state, record date, empty register and validation")
    void rejections() throws Exception {
        Campaign campaign = campaign("DISTRIBUTION");
        Campaign selling = campaign("SALES");
        ledgerHolders(campaign.id(), Map.of());

        assertThat(distribute(campaign, UUID.randomUUID(), "issuer", "distribution-key-0003", 1_000,
                LocalDate.now(ZoneOffset.UTC)).getStatusCode().value()).isEqualTo(404);
        assertThat(distribute(selling, selling.issuer(), "issuer", "distribution-key-0004", 1_000, LocalDate.now(ZoneOffset.UTC))
                .getStatusCode().value()).isEqualTo(409);
        assertThat(distribute(campaign, campaign.issuer(), "issuer", "distribution-key-0005", 1_000,
                LocalDate.now(ZoneOffset.UTC).plusDays(2)).getStatusCode().value()).isEqualTo(422);
        assertThat(distribute(campaign, campaign.issuer(), "issuer", "short", 1_000, LocalDate.now(ZoneOffset.UTC))
                .getStatusCode().value()).isEqualTo(400);
        assertThat(distribute(campaign, campaign.issuer(), "investor", "distribution-key-0006", 1_000,
                LocalDate.now(ZoneOffset.UTC)).getStatusCode().value()).isEqualTo(403);
        UUID empty = UUID.fromString(JSON.readTree(distribute(campaign, UUID.randomUUID(), "admin",
                "distribution-key-0007", 1_000, LocalDate.now(ZoneOffset.UTC)).getBody()).path("id").asString());
        assertThat(awaitStatus(empty, campaign.issuer(), "FAILED").path("paidMinor").asLong()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/distributions/" + empty, UUID.randomUUID(), "issuer", null, null)
                .getStatusCode().value()).isEqualTo(404);
        TestSupport.STUBS.verify(0, postRequestedFor(urlEqualTo("/payouts")));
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
