package chnu.edu.campaign;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.campaign.application.CampaignService;
import chnu.edu.campaign.application.RemainingReconciler;
import chnu.edu.campaign.domain.Campaign;
import chnu.edu.campaign.domain.CampaignStatus;
import chnu.edu.campaign.domain.DomainException;
import com.atlassian.oai.validator.model.Request;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Campaign Service на PostgreSQL, Redis і Kafka: UC-01 (кроки 1–5, 11), DF-3, автомат кампанії, звірка. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CampaignServiceIT {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long SHARE_PRICE = 50_000;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private StringRedisTemplate redis;

    @Autowired
    private CampaignService campaigns;

    @Autowired
    private RemainingReconciler reconciler;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
        registry.add("campaign.topics.saga-events", () -> "ledger.events.campaign-it");
        registry.add("campaign.reconciliation.interval", () -> "1h");
    }

    private record Fixture(UUID campaignId, UUID issuerUser, UUID verifier, UUID stageId) {
    }

    /** Кампанія в стані FUNDRAISING з двома етапами (30 % і 70 %) і призначеним верифікатором. */
    private Fixture fundraising(long targetMinor) {
        UUID issuerUser = UUID.randomUUID();
        UUID issuer = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO issuers (id, user_id, legal_name, region_code, industry_code, founded_on, created_at,
                                     updated_at)
                VALUES (?, ?, 'ФГ Колос', 'UA-73', '01.11', DATE '2018-03-01', now(), now())
                """, issuer, issuerUser);
        UUID campaignId = UUID.randomUUID();
        campaigns.create(new Campaign(campaignId, issuer, issuerUser, "Пшениця 2027", Campaign.ContractType.FORWARD,
                CampaignStatus.DRAFT, targetMinor, SHARE_PRICE, Instant.now().plus(Duration.ofDays(30)), 0));
        UUID verifier = UUID.randomUUID();
        UUID stageId = UUID.randomUUID();
        jdbc.update("INSERT INTO work_stages (id, campaign_id, seq, title, tranche_bp, status, verifier_id)"
                + " VALUES (?, ?, 1, 'Посів', 3000, 'SUBMITTED', ?)", stageId, campaignId, verifier);
        jdbc.update("INSERT INTO work_stages (id, campaign_id, seq, title, tranche_bp, status, verifier_id)"
                + " VALUES (?, ?, 2, 'Збір урожаю', 7000, 'PENDING', ?)", UUID.randomUUID(), campaignId, verifier);
        campaigns.transition(campaignId, CampaignStatus.FUNDRAISING, issuerUser, "published");
        return new Fixture(campaignId, issuerUser, verifier, stageId);
    }

    @Test
    @DisplayName("SRS-FUN-04, UC-01 steps 1-5: investment reserves the remaining amount; a repeat returns the same one")
    void investReservesRemainingIdempotently() throws Exception {
        Fixture f = fundraising(10_000_000);
        UUID investor = UUID.randomUUID();

        ResponseEntity<String> created = invest(f.campaignId(), investor, "invest-key-000001", 250_000);
        ResponseEntity<String> repeated = invest(f.campaignId(), investor, "invest-key-000001", 250_000);

        assertThat(created.getStatusCode().value()).isEqualTo(201);
        JsonNode investment = JSON.readTree(created.getBody());
        assertThat(investment.path("status").asText()).isEqualTo("RESERVED");
        assertThat(investment.path("shares").asLong()).isEqualTo(5);
        assertThat(created.getHeaders().getLocation()).hasToString("/api/v1/investments/" + investment.path("id").asText());
        assertThat(JSON.readTree(repeated.getBody()).path("id")).isEqualTo(investment.path("id"));
        assertThat(remaining(f.campaignId())).isEqualTo(10_000_000 - 250_000);
        assertThat(redis.getExpire("reservation:" + investment.path("id").asText())).isBetween(800L, 900L);
        awaitEvent("InvestmentReserved", investment.path("id").asText());
    }

    @Test
    @DisplayName("AF-01A, AF-01B, SRS-FUN-02: 422 for non-multiple or excessive amount, 409 when closed, 403, 404")
    void investmentRejections() {
        Fixture f = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();

        assertProblem(invest(f.campaignId(), investor, "key-not-multiple-1", 260_000), 422, "amount-not-multiple");
        assertProblem(invest(f.campaignId(), investor, "key-too-much-00001", 1_050_000), 422,
                "insufficient-remaining");
        assertProblem(invest(f.campaignId(), f.issuerUser(), "key-own-campaign-1", 250_000), 403, "own-campaign");
        assertProblem(invest(UUID.randomUUID(), investor, "key-unknown-00001", 250_000), 404, "campaign-not-found");
        campaigns.transition(f.campaignId(), CampaignStatus.CANCELLED, f.issuerUser(), "cancelled");
        assertProblem(invest(f.campaignId(), investor, "key-cancelled-0001", 250_000), 409, "campaign-not-fundraising");
        assertThat(remaining(f.campaignId())).isEqualTo(1_000_000);
    }

    @Test
    @DisplayName("SRS-FUN-04, SRS-NFR-PERF-02 (logic): concurrent investments never exceed the campaign target")
    void concurrentInvestmentsDoNotOversubscribe() throws Exception {
        Fixture f = fundraising(50_000_000);
        ExecutorService pool = Executors.newFixedThreadPool(32);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            String key = "concurrent-key-" + String.format("%05d", i);
            calls.add(() -> invest(f.campaignId(), UUID.randomUUID(), key, 1_000_000).getStatusCode().value());
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : pool.invokeAll(calls)) {
            statuses.add(future.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(50);
        assertThat(statuses).filteredOn(s -> s == 422).hasSize(150);
        assertThat(jdbc.queryForObject("SELECT SUM(amount_minor) FROM investments WHERE campaign_id = ?", Long.class,
                f.campaignId())).isEqualTo(50_000_000);
        assertThat(remaining(f.campaignId())).isZero();
    }

    @Test
    @DisplayName("UC-01 step 11, SRS-FUN-05, SRS-NFR-REL-02: saga events update the investment once and fund the campaign")
    void sagaEvents() throws Exception {
        Fixture f = fundraising(500_000);
        UUID investor = UUID.randomUUID();
        UUID first = UUID.fromString(JSON.readTree(invest(f.campaignId(), investor, "saga-key-00000001", 250_000)
                .getBody()).path("id").asText());
        UUID second = UUID.fromString(JSON.readTree(invest(f.campaignId(), investor, "saga-key-00000002", 250_000)
                .getBody()).path("id").asText());
        UUID failedEvent = UUID.randomUUID();

        sagaEvent(UUID.randomUUID(), "InvestmentPaymentPending", first, "https://psp.local/pay/1");
        awaitTrue(() -> "PAYMENT_PENDING".equals(status(first)));
        assertThat(JSON.readTree(get("/api/v1/investments/" + first, investor, "investor").getBody())
                .path("paymentUrl").asText()).isEqualTo("https://psp.local/pay/1");

        sagaEvent(failedEvent, "InvestmentFailed", second, null);
        sagaEvent(failedEvent, "InvestmentFailed", second, null);
        awaitTrue(() -> "FAILED".equals(status(second)));
        Thread.sleep(500);
        assertThat(remaining(f.campaignId())).isEqualTo(250_000);
        assertThat(redis.hasKey("reservation:" + second)).isFalse();

        UUID third = UUID.fromString(JSON.readTree(invest(f.campaignId(), investor, "saga-key-00000003", 250_000)
                .getBody()).path("id").asText());
        sagaEvent(UUID.randomUUID(), "InvestmentConfirmed", first, null);
        sagaEvent(UUID.randomUUID(), "InvestmentConfirmed", third, null);
        awaitTrue(() -> "ESCROW".equals(campaignStatus(f.campaignId())));
        assertThat(status(first)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject("SELECT actor_id FROM campaign_transitions WHERE campaign_id = ?"
                + " AND to_status = 'ESCROW'", UUID.class, f.campaignId())).isEqualTo(new UUID(0, 0));
    }

    @Test
    @DisplayName("SRS-FUN-04: own investments are listed with cursor pagination; foreign ones are not found")
    void listAndGet() throws Exception {
        Fixture f = fundraising(10_000_000);
        UUID investor = UUID.randomUUID();
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            ids.add(JSON.readTree(invest(f.campaignId(), investor, "page-key-0000000" + i, 100_000).getBody())
                    .path("id").asText());
        }

        JsonNode page1 = JSON.readTree(get("/api/v1/investments?limit=2", investor, "investor").getBody());
        assertThat(page1.path("items")).hasSize(2);
        assertThat(page1.path("items").get(0).path("id").asText()).isEqualTo(ids.get(2));
        String cursor = page1.path("nextCursor").asText();
        JsonNode page2 = JSON.readTree(get("/api/v1/investments?limit=2&cursor=" + cursor, investor, "investor")
                .getBody());
        assertThat(page2.path("items")).hasSize(1);
        assertThat(page2.path("items").get(0).path("id").asText()).isEqualTo(ids.get(0));
        assertThat(page2.has("nextCursor")).isFalse();
        assertThat(JSON.readTree(get("/api/v1/investments?status=FAILED", investor, "investor").getBody())
                .path("items")).isEmpty();
        assertThat(get("/api/v1/investments?cursor=AAAA", investor, "investor").getStatusCode().value()).isEqualTo(400);
        assertThat(get("/api/v1/investments?limit=101", investor, "investor").getStatusCode().value()).isEqualTo(400);

        assertThat(get("/api/v1/investments/" + ids.get(0), UUID.randomUUID(), "investor").getStatusCode().value())
                .isEqualTo(404);
        assertThat(get("/api/v1/investments/" + ids.get(0), UUID.randomUUID(), "admin").getStatusCode().value())
                .isEqualTo(200);
    }

    @Test
    @DisplayName("SRS-FUN-12, DF-3: only the assigned verifier approves a submitted stage; StageApproved is published")
    void stageDecision() throws Exception {
        Fixture f = fundraising(500_000);
        jdbc.update("UPDATE campaigns SET status = 'ESCROW' WHERE id = ?", f.campaignId());
        String path = "/api/v1/campaigns/" + f.campaignId() + "/stages/" + f.stageId() + "/decision";

        assertThat(decide(path, UUID.randomUUID(), "{\"decision\":\"APPROVED\"}").getStatusCode().value())
                .isEqualTo(404);
        assertThat(decide(path, f.verifier(), "{\"decision\":\"REJECTED\"}").getStatusCode().value()).isEqualTo(400);
        ResponseEntity<String> approved = decide(path, f.verifier(), "{\"decision\":\"APPROVED\"}");
        assertThat(approved.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(approved.getBody()).path("status").asText()).isEqualTo("APPROVED");
        assertThat(decide(path, f.verifier(), "{\"decision\":\"APPROVED\"}").getStatusCode().value()).isEqualTo(200);
        assertThat(decide(path, f.verifier(), "{\"decision\":\"REJECTED\",\"comment\":\"ні\"}").getStatusCode()
                .value()).isEqualTo(409);
        assertThat(campaignStatus(f.campaignId())).isEqualTo("STAGES_IN_PROGRESS");
        awaitEvent("StageApproved", f.stageId().toString());
    }

    @Test
    @DisplayName("SRS-FUN-02, SRS-FUN-03, SRS-NFR-DATA-02: invalid transitions are rejected; the audit journal is append-only")
    void lifecycleAndAudit() throws SQLException {
        Fixture f = fundraising(500_000);

        assertThatThrownBy(() -> campaigns.transition(f.campaignId(), CampaignStatus.SALES, f.issuerUser(), null))
                .isInstanceOf(DomainException.class)
                .satisfies(e -> assertThat(((DomainException) e).kind()).isEqualTo(DomainException.Kind.CONFLICT));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM campaign_transitions WHERE campaign_id = ?"
                + " AND actor_id = ? AND from_status = 'DRAFT' AND to_status = 'FUNDRAISING'", Long.class,
                f.campaignId(), f.issuerUser())).isEqualTo(1);

        Properties credentials = new Properties();
        credentials.put("user", TestSupport.APP_USER);
        credentials.put("password", TestSupport.APP_PASSWORD);
        try (Connection connection = DriverManager.getConnection(TestSupport.POSTGRES.getJdbcUrl(), credentials);
             Statement statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.executeUpdate("UPDATE campaign_transitions SET reason = 'x'"))
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> statement.executeUpdate("DELETE FROM campaign_transitions"))
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    @DisplayName("2.7.4, EF-01C: reconciliation restores a lost release only when the gap is observed twice")
    void reconciliation() {
        Fixture f = fundraising(1_000_000);
        redis.opsForValue().decrement("campaign:" + f.campaignId() + ":remaining", 300_000);

        reconciler.reconcile();
        assertThat(remaining(f.campaignId())).isEqualTo(700_000);
        reconciler.reconcile();
        assertThat(remaining(f.campaignId())).isEqualTo(1_000_000);

        redis.delete("campaign:" + f.campaignId() + ":remaining");
        reconciler.reconcile();
        assertThat(remaining(f.campaignId())).isEqualTo(1_000_000);
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01, SRS-NFR-SEC-02, SRS-NFR-SEC-05: 401, 403 for wrong roles, 400 for bad requests")
    void security() {
        Fixture f = fundraising(1_000_000);
        String path = "/api/v1/campaigns/" + f.campaignId() + "/investments";
        HttpHeaders anonymous = new HttpHeaders();
        anonymous.setContentType(MediaType.APPLICATION_JSON);
        anonymous.set("Idempotency-Key", "anonymous-key-0001");
        assertThat(rest.exchange(path, HttpMethod.POST, new HttpEntity<>("{\"amountMinor\":250000}", anonymous),
                String.class).getStatusCode().value()).isEqualTo(401);
        for (String role : List.of("issuer", "verifier", "admin", "service")) {
            assertThat(exchange(HttpMethod.POST, path, UUID.randomUUID(), role, "role-key-0000000001",
                    "{\"amountMinor\":250000}").getStatusCode().value()).isEqualTo(403);
        }
        assertThat(get("/api/v1/investments", UUID.randomUUID(), "verifier").getStatusCode().value()).isEqualTo(403);
        assertThat(decide("/api/v1/campaigns/" + f.campaignId() + "/stages/" + f.stageId() + "/decision",
                f.verifier(), "{\"decision\":\"APPROVED\"}", "investor").getStatusCode().value()).isEqualTo(403);
        assertThat(exchange(HttpMethod.POST, path, UUID.randomUUID(), "investor", "bad", "{\"amountMinor\":250000}")
                .getStatusCode().value()).isEqualTo(400);
        assertThat(exchange(HttpMethod.POST, path, UUID.randomUUID(), "investor", "valid-key-00000001",
                "{\"amountMinor\":250000,\"status\":\"CONFIRMED\"}").getStatusCode().value()).isEqualTo(400);
        assertThat(exchange(HttpMethod.POST, path, UUID.randomUUID(), "investor", "valid-key-00000002",
                "{\"amountMinor\":99999}").getStatusCode().value()).isEqualTo(400);
    }

    private ResponseEntity<String> invest(UUID campaignId, UUID investor, String key, long amount) {
        return exchange(HttpMethod.POST, "/api/v1/campaigns/" + campaignId + "/investments", investor, "investor",
                key, "{\"amountMinor\":" + amount + "}");
    }

    private ResponseEntity<String> get(String path, UUID subject, String role) {
        return exchange(HttpMethod.GET, path, subject, role, null, null);
    }

    private ResponseEntity<String> decide(String path, UUID verifier, String body) {
        return decide(path, verifier, body, "verifier");
    }

    private ResponseEntity<String> decide(String path, UUID verifier, String body, String role) {
        return exchange(HttpMethod.PUT, path, verifier, role, null, body);
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, UUID subject, String role, String key,
                                            String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(subject, role));
        if (key != null) {
            headers.set("Idempotency-Key", key);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
        Map<String, List<String>> responseHeaders = new HashMap<>(response.getHeaders());
        String contractPath = path.contains("?") ? path.substring(0, path.indexOf('?')) : path;
        OpenApiContract.assertResponseMatches(Request.Method.valueOf(method.name()), contractPath,
                response.getStatusCode().value(), response.getHeaders().getContentType() == null ? null
                        : response.getHeaders().getContentType().toString(), response.getBody(), responseHeaders);
        return response;
    }

    private static void assertProblem(ResponseEntity<String> response, int status, String slug) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody()).contains("/problems/" + slug);
    }

    private long remaining(UUID campaignId) {
        return Long.parseLong(redis.opsForValue().get("campaign:" + campaignId + ":remaining"));
    }

    private String status(UUID investmentId) {
        return jdbc.queryForObject("SELECT status::text FROM investments WHERE id = ?", String.class, investmentId);
    }

    private String campaignStatus(UUID campaignId) {
        return jdbc.queryForObject("SELECT status::text FROM campaigns WHERE id = ?", String.class, campaignId);
    }

    private void sagaEvent(UUID eventId, String type, UUID investmentId, String paymentUrl) throws Exception {
        Map<String, Object> payload = new HashMap<>();
        payload.put("investmentId", investmentId.toString());
        if (paymentUrl != null) {
            payload.put("paymentUrl", paymentUrl);
        }
        String value = JSON.writeValueAsString(Map.of("eventId", eventId.toString(), "eventType", type,
                "schemaVersion", 1, "payload", payload));
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, TestSupport.KAFKA.getBootstrapServers());
        try (KafkaProducer<String, String> producer =
                     new KafkaProducer<>(props, new StringSerializer(), new StringSerializer())) {
            producer.send(new ProducerRecord<>("ledger.events.campaign-it", investmentId.toString(), value)).get();
        }
    }

    private void awaitEvent(String type, String payloadId) throws IOException {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, TestSupport.KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("campaign.events"));
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    JsonNode event = JSON.readTree(record.value());
                    if (type.equals(event.path("eventType").asText()) && record.value().contains(payloadId)) {
                        return;
                    }
                }
            }
        }
        throw new AssertionError("Event " + type + " for " + payloadId + " was not published");
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition").isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
