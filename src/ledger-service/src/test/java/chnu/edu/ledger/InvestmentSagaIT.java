package chnu.edu.ledger;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import chnu.edu.ledger.adapter.in.web.WebhookSignatureVerifier;
import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InvestmentSagaIT {

    private static final String WEBHOOK = "/api/v1/webhooks/payments";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long AMOUNT = 250_000;
    private static final long SHARES = 5;
    private static final KafkaProducer<String, String> PRODUCER = producer();

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    private final WebhookSignatureVerifier signer = new WebhookSignatureVerifier(TestSupport.WEBHOOK_SECRET,
            Duration.ofSeconds(300), Clock.systemUTC());

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
    }

    @AfterAll
    static void closeProducer() {
        PRODUCER.close();
    }

    @BeforeEach
    void resetProvider() {
        TestSupport.PSP.resetAll();
    }

    @AfterEach
    @DisplayName("SRS-NFR-REL-01: postings of every unit sum to zero and balances equal posting sums")
    void ledgerInvariants() {
        assertThat(jdbc.queryForList("SELECT entry_id FROM postings GROUP BY entry_id, account_id IN"
                + " (SELECT id FROM accounts WHERE currency IS NULL) HAVING SUM(amount_minor) <> 0")).isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM accounts a
                WHERE a.balance_minor <> (SELECT COALESCE(SUM(p.amount_minor), 0) FROM postings p
                                          WHERE p.account_id = a.id)
                """, Long.class)).isZero();
    }

    private record Investment(UUID id, UUID campaignId, UUID investorId) {
    }

    private Investment reserve() {
        Investment investment = new Investment(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        publishReserved(UUID.randomUUID(), investment);
        return investment;
    }

    private void publishReserved(UUID eventId, Investment investment) {
        Map<String, Object> payload = Map.of("investmentId", investment.id(), "campaignId", investment.campaignId(),
                "investorId", investment.investorId(), "amountMinor", AMOUNT, "shares", SHARES);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", "InvestmentReserved");
        envelope.put("aggregateType", "Investment");
        envelope.put("aggregateId", investment.id());
        envelope.put("payload", payload);
        try {
            PRODUCER.send(new ProducerRecord<>("campaign.events", investment.campaignId().toString(),
                    JSON.writeValueAsString(envelope))).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void providerAccepts(UUID investmentId) {
        TestSupport.PSP.stubFor(post(urlEqualTo("/payments"))
                .withHeader("X-Api-Key", equalTo(TestSupport.PSP_API_KEY))
                .withRequestBody(matchingJsonPath("$.orderRef", equalTo(investmentId.toString())))
                .willReturn(aResponse().withStatus(201).withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"paymentId": "pay-%1$s", "orderRef": "%1$s", "amountMinor": %2$d,
                                 "status": "PENDING", "paymentUrl": "http://psp.test/pay/%1$s"}
                                """.formatted(investmentId, AMOUNT))));
    }

    private static void providerStatus(UUID investmentId, String status) {
        TestSupport.PSP.stubFor(get(urlEqualTo("/payments/" + investmentId))
                .willReturn(aResponse().withStatus(200).withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"paymentId": "pay-%1$s", "orderRef": "%1$s", "amountMinor": %2$d,
                                 "status": "%3$s", "paymentUrl": "http://psp.test/pay/%1$s"}
                                """.formatted(investmentId, AMOUNT, status))));
        TestSupport.PSP.stubFor(post(urlEqualTo("/payments/" + investmentId + "/cancel"))
                .willReturn(aResponse().withStatus(200)));
        TestSupport.PSP.stubFor(post(urlEqualTo("/payments/" + investmentId + "/refund"))
                .willReturn(aResponse().withStatus(200)));
    }

    private ResponseEntity<String> webhook(UUID eventId, UUID investmentId, String status, long amount) {
        String body = """
                {"eventId": "%s", "paymentId": "pay-%s", "investmentId": "%s", "status": "%s",
                 "amountMinor": %d, "occurredAt": "%s"}
                """.formatted(eventId, investmentId, investmentId, status, amount, Instant.now());
        long timestamp = Instant.now().getEpochSecond();
        return send(body, timestamp, signer.signHex(timestamp, body.getBytes(StandardCharsets.UTF_8)));
    }

    private ResponseEntity<String> send(String body, long timestamp, String signature) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-Timestamp", Long.toString(timestamp));
        headers.set("X-Signature", signature);
        return rest.postForEntity(WEBHOOK, new HttpEntity<>(body, headers), String.class);
    }

    private String sagaStatus(UUID investmentId) {
        List<String> status = jdbc.queryForList("SELECT status::text FROM saga_instances WHERE business_key = ?",
                String.class, investmentId);
        return status.isEmpty() ? null : status.get(0);
    }

    private List<String> events(UUID investmentId) {
        return jdbc.queryForList("SELECT event_type FROM ledger_outbox WHERE aggregate_id = ? ORDER BY created_at",
                String.class, investmentId);
    }

    private JsonNode eventPayload(UUID investmentId, String type) throws IOException {
        return JSON.readTree(jdbc.queryForObject("SELECT payload::text FROM ledger_outbox WHERE aggregate_id = ?"
                + " AND event_type = ?", String.class, investmentId, type));
    }

    private long balance(UUID ownerId, String type, UUID instrumentId) {
        List<Long> balances = jdbc.queryForList("SELECT balance_minor FROM accounts WHERE owner_id = ?"
                + " AND account_type = CAST(? AS account_type) AND instrument_id IS NOT DISTINCT FROM ?",
                Long.class, ownerId, type, instrumentId);
        return balances.isEmpty() ? 0 : balances.get(0);
    }

    private static void await(BooleanSupplier condition, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met within %s", timeout).isLessThan(deadline);
            Thread.sleep(50);
        }
    }

    private Investment awaitingPayment() throws InterruptedException {
        UUID id = UUID.randomUUID();
        providerAccepts(id);
        Investment investment = new Investment(id, UUID.randomUUID(), UUID.randomUUID());
        publishReserved(UUID.randomUUID(), investment);
        await(() -> "AWAITING_PAYMENT".equals(sagaStatus(id)), Duration.ofSeconds(15));
        return investment;
    }

    @Test
    @DisplayName("UC-01 Happy Path, SRS-FUN-11: payment request, signed webhook, escrow postings and share issue")
    void happyPath() throws Exception {
        Investment investment = awaitingPayment();
        assertThat(eventPayload(investment.id(), "InvestmentPaymentPending").path("paymentUrl").asString())
                .isEqualTo("http://psp.test/pay/" + investment.id());
        TestSupport.PSP.verify(1, postRequestedFor(urlEqualTo("/payments"))
                .withHeader("Idempotency-Key", equalTo(investment.id().toString())));

        UUID eventId = UUID.randomUUID();
        ResponseEntity<String> accepted = webhook(eventId, investment.id(), "SUCCEEDED", AMOUNT);
        ResponseEntity<String> repeated = webhook(eventId, investment.id(), "SUCCEEDED", AMOUNT);

        assertThat(accepted.getStatusCode().value()).isEqualTo(204);
        assertThat(repeated.getStatusCode().value()).isEqualTo(204);
        OpenApiContract.assertResponseMatches(Request.Method.POST, WEBHOOK, 204, null, null, Map.of());
        assertThat(sagaStatus(investment.id())).isEqualTo("COMPLETED");
        assertThat(events(investment.id())).containsExactly("InvestmentPaymentPending", "InvestmentConfirmed");
        assertThat(balance(investment.campaignId(), "ESCROW", null)).isEqualTo(AMOUNT);
        assertThat(balance(investment.investorId(), "SHARES", investment.campaignId())).isEqualTo(SHARES);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM journal_entries WHERE reference_id = ?", Long.class,
                investment.id())).isEqualTo(1);
        JsonNode confirmed = eventPayload(investment.id(), "InvestmentConfirmed");
        assertThat(confirmed.path("amountMinor").asLong()).isEqualTo(AMOUNT);
        assertThat(confirmed.path("shares").asLong()).isEqualTo(SHARES);
    }

    @Test
    @DisplayName("SRS-NFR-REL-02: a duplicated InvestmentReserved message creates one saga and one payment request")
    void duplicateReservationMessage() throws Exception {
        UUID id = UUID.randomUUID();
        providerAccepts(id);
        Investment investment = new Investment(id, UUID.randomUUID(), UUID.randomUUID());
        UUID eventId = UUID.randomUUID();
        publishReserved(eventId, investment);
        publishReserved(eventId, investment);
        publishReserved(UUID.randomUUID(), investment);

        await(() -> "AWAITING_PAYMENT".equals(sagaStatus(id)), Duration.ofSeconds(15));
        Thread.sleep(500);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM saga_instances WHERE business_key = ?", Long.class, id))
                .isEqualTo(1);
        TestSupport.PSP.verify(1, postRequestedFor(urlEqualTo("/payments")));
    }

    @Test
    @DisplayName("2.4.5, API-REQ-07: wrong signature, stale timestamp and malformed body are rejected")
    void webhookSecurity() throws Exception {
        Investment investment = awaitingPayment();
        String body = """
                {"eventId": "%s", "paymentId": "p", "investmentId": "%s", "status": "SUCCEEDED",
                 "amountMinor": %d, "occurredAt": "%s"}
                """.formatted(UUID.randomUUID(), investment.id(), AMOUNT, Instant.now());
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        long now = Instant.now().getEpochSecond();

        ResponseEntity<String> forged = send(body, now, signer.signHex(now, "{}".getBytes(StandardCharsets.UTF_8)));
        ResponseEntity<String> stale = send(body, now - 301, signer.signHex(now - 301, bytes));
        ResponseEntity<String> notHex = send(body, now, "x".repeat(64));
        String malformed = "{\"eventId\": \"not-a-uuid\"}";
        ResponseEntity<String> invalid = send(malformed, now,
                signer.signHex(now, malformed.getBytes(StandardCharsets.UTF_8)));
        String tooLarge = " ".repeat(17 * 1024);
        ResponseEntity<String> oversized = send(tooLarge, now,
                signer.signHex(now, tooLarge.getBytes(StandardCharsets.UTF_8)));

        assertThat(forged.getStatusCode().value()).isEqualTo(401);
        assertThat(stale.getStatusCode().value()).isEqualTo(401);
        assertThat(notHex.getStatusCode().value()).isEqualTo(401);
        assertThat(invalid.getStatusCode().value()).isEqualTo(400);
        assertThat(oversized.getStatusCode().value()).isEqualTo(413);
        for (ResponseEntity<String> response : List.of(forged, invalid, oversized)) {
            OpenApiContract.assertResponseMatches(Request.Method.POST, WEBHOOK, response.getStatusCode().value(),
                    response.getHeaders().getContentType().toString(), response.getBody(), Map.of());
        }
        assertThat(sagaStatus(investment.id())).isEqualTo("AWAITING_PAYMENT");
        assertThat(balance(investment.campaignId(), "ESCROW", null)).isZero();
    }

    @Test
    @DisplayName("AF-01C, SRS-FUN-05: declined payment compensates the investment")
    void paymentDeclined() throws Exception {
        Investment investment = awaitingPayment();

        assertThat(webhook(UUID.randomUUID(), investment.id(), "FAILED", AMOUNT).getStatusCode().value())
                .isEqualTo(204);

        assertThat(sagaStatus(investment.id())).isEqualTo("COMPENSATED");
        assertThat(events(investment.id())).containsExactly("InvestmentPaymentPending", "InvestmentFailed");
        assertThat(eventPayload(investment.id(), "InvestmentFailed").path("amountMinor").asLong()).isEqualTo(AMOUNT);
    }

    @Test
    @DisplayName("EF-01A, SRS-NFR-REL-06: three failed payment requests with 2 and 4 s back-off compensate")
    void providerUnavailable() throws Exception {
        TestSupport.PSP.stubFor(post(urlEqualTo("/payments")).willReturn(aResponse().withStatus(503)));
        Investment investment = reserve();

        await(() -> "COMPENSATED".equals(sagaStatus(investment.id())), Duration.ofSeconds(20));

        TestSupport.PSP.verify(3, postRequestedFor(urlEqualTo("/payments")));
        assertThat(jdbc.queryForObject("SELECT attempts FROM saga_instances WHERE business_key = ?", Integer.class,
                investment.id())).isEqualTo(3);
        assertThat(events(investment.id())).containsExactly("InvestmentFailed");
    }

    @Test
    @DisplayName("EF-01B: a lost webhook is resolved by a status query after the deadline (paid -> COMPLETED)")
    void lostWebhookPaid() throws Exception {
        Investment investment = awaitingPayment();
        providerStatus(investment.id(), "SUCCEEDED");

        await(() -> "COMPLETED".equals(sagaStatus(investment.id())),
                TestSupport.PAYMENT_DEADLINE.plusSeconds(10));

        assertThat(balance(investment.campaignId(), "ESCROW", null)).isEqualTo(AMOUNT);
        assertThat(events(investment.id())).containsExactly("InvestmentPaymentPending", "InvestmentConfirmed");
    }

    @Test
    @DisplayName("EF-01B, step 5: unpaid saga is cancelled after the deadline; a late payment is refunded")
    void latePaymentRefunded() throws Exception {
        Investment investment = awaitingPayment();
        providerStatus(investment.id(), "PENDING");

        await(() -> "COMPENSATED".equals(sagaStatus(investment.id())),
                TestSupport.PAYMENT_DEADLINE.plusSeconds(10));
        TestSupport.PSP.verify(1, postRequestedFor(urlEqualTo("/payments/" + investment.id() + "/cancel")));

        assertThat(webhook(UUID.randomUUID(), investment.id(), "SUCCEEDED", AMOUNT).getStatusCode().value())
                .isEqualTo(204);

        assertThat(sagaStatus(investment.id())).isEqualTo("REFUNDED");
        TestSupport.PSP.verify(1, postRequestedFor(urlEqualTo("/payments/" + investment.id() + "/refund")));
        assertThat(events(investment.id()))
                .containsExactly("InvestmentPaymentPending", "InvestmentFailed", "InvestmentRefunded");
        assertThat(balance(investment.campaignId(), "ESCROW", null)).isZero();
    }

    @Test
    @DisplayName("2.4.5: a webhook amount that differs from the saga goes to manual review without postings")
    void amountMismatch() throws Exception {
        Investment investment = awaitingPayment();

        assertThat(webhook(UUID.randomUUID(), investment.id(), "SUCCEEDED", AMOUNT - 100).getStatusCode().value())
                .isEqualTo(204);

        assertThat(jdbc.queryForObject("SELECT current_step FROM saga_instances WHERE business_key = ?",
                String.class, investment.id())).isEqualTo("MANUAL_REVIEW");
        Thread.sleep(TestSupport.PAYMENT_DEADLINE.toMillis() + 500);
        assertThat(sagaStatus(investment.id())).isEqualTo("AWAITING_PAYMENT");
        assertThat(balance(investment.campaignId(), "ESCROW", null)).isZero();
        assertThat(webhook(UUID.randomUUID(), UUID.randomUUID(), "SUCCEEDED", AMOUNT).getStatusCode().value())
                .isEqualTo(204);
    }

    private static KafkaProducer<String, String> producer() {
        Properties props = new Properties();
        props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, TestSupport.KAFKA.getBootstrapServers());
        props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        return new KafkaProducer<>(props);
    }
}
