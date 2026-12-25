package chnu.edu.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import com.atlassian.oai.validator.model.Request;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TrancheReleaseIT {

    private static final UUID PLATFORM = new UUID(0, 0);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final KafkaProducer<String, String> PRODUCER = producer();

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        TestSupport.register(registry);
    }

    @AfterAll
    static void closeProducer() {
        PRODUCER.close();
    }

    private void stageApproved(UUID eventId, UUID campaignId, UUID stageId, UUID issuer, int cumulativeBp) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("eventType", "StageApproved");
        envelope.put("payload", Map.of("campaignId", campaignId, "stageId", stageId, "trancheBp", 1,
                "verifierId", UUID.randomUUID(), "cumulativeTrancheBp", cumulativeBp, "issuerUserId", issuer));
        try {
            PRODUCER.send(new ProducerRecord<>("campaign.events", campaignId.toString(),
                    JSON.writeValueAsString(envelope))).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    @DisplayName("SRS-FUN-11, SRS-FUN-12, DF-3: approved stages release tranches from escrow to the issuer; the last one drains it")
    void tranches() throws Exception {
        UUID campaignId = UUID.randomUUID();
        UUID issuer = UUID.randomUUID();
        transactions.executeWithoutResult(status -> transfer(account(PLATFORM, "PLATFORM", "CLEARING", null, "UAH"),
                account(campaignId, "PLATFORM", "ESCROW", null, "UAH"), 1_000_001));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        stageApproved(event, campaignId, first, issuer, 3_000);
        stageApproved(event, campaignId, first, issuer, 3_000);
        stageApproved(UUID.randomUUID(), campaignId, first, issuer, 3_000);
        await(() -> issuerCash(issuer) == 300_000);
        stageApproved(UUID.randomUUID(), campaignId, second, issuer, 10_000);
        await(() -> issuerCash(issuer) == 1_000_001);

        assertThat(balance(campaignId, "ESCROW")).isZero();
        assertThat(jdbc.queryForList("SELECT amount_minor FROM escrow_tranches WHERE campaign_id = ?"
                + " ORDER BY released_at", Long.class, campaignId)).containsExactly(300_000L, 700_001L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_outbox WHERE event_type = 'TrancheReleased'"
                + " AND payload ->> 'campaignId' = ?", Long.class, campaignId.toString())).isEqualTo(2);
    }

    @Test
    @DisplayName("SRS-FUN-17: the holder register sums SHARES and RESERVED_SHARES of each owner at the given time")
    void holderRegister() throws Exception {
        UUID instrument = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            UUID clearing = account(PLATFORM, "PLATFORM", "CLEARING", instrument, null);
            transfer(clearing, account(alice, "INVESTOR", "SHARES", instrument, null), 7);
            transfer(clearing, account(alice, "INVESTOR", "RESERVED_SHARES", instrument, null), 3);
            transfer(clearing, account(bob, "INVESTOR", "SHARES", instrument, null), 5);
        });
        Instant after = Instant.now().plusSeconds(1);
        Instant before = Instant.now().minusSeconds(3_600);

        JsonNode now = register(instrument, after, "service");
        JsonNode past = register(instrument, before, "service");

        Map<String, Long> holders = new HashMap<>();
        now.path("holders").forEach(h -> holders.put(h.path("holderId").asString(), h.path("shares").asLong()));
        assertThat(holders).containsEntry(alice.toString(), 10L).containsEntry(bob.toString(), 5L).hasSize(2);
        assertThat(past.path("holders")).isEmpty();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token("investor"));
        assertThat(rest.exchange("/internal/v1/instruments/" + instrument + "/holders?asOf=" + after,
                HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode().value()).isEqualTo(403);
    }

    private JsonNode register(UUID instrument, Instant asOf, String role) throws IOException {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(role));
        String path = "/internal/v1/instruments/" + instrument + "/holders";
        ResponseEntity<String> response = rest.exchange(path + "?asOf=" + asOf, HttpMethod.GET,
                new HttpEntity<>(headers), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        OpenApiContract.assertResponseMatches(Request.Method.GET, path, 200,
                response.getHeaders().getContentType().toString(), response.getBody(), Map.of());
        return JSON.readTree(response.getBody());
    }

    private long issuerCash(UUID issuer) {
        return balance(issuer, "CASH");
    }

    private long balance(UUID owner, String type) {
        List<Long> values = jdbc.queryForList("SELECT balance_minor FROM accounts WHERE owner_id = ?"
                + " AND account_type = CAST(? AS account_type) AND currency = 'UAH'", Long.class, owner, type);
        return values.isEmpty() ? 0 : values.get(0);
    }

    private UUID account(UUID owner, String ownerType, String type, UUID instrument, String currency) {
        jdbc.update("""
                INSERT INTO accounts (id, owner_id, owner_type, account_type, instrument_id, currency, balance_minor,
                                      created_at)
                VALUES (?, ?, CAST(? AS owner_type), CAST(? AS account_type), ?, ?, 0, now())
                ON CONFLICT ON CONSTRAINT accounts_owner_type_currency_instrument_uk DO NOTHING
                """, UUID.randomUUID(), owner, ownerType, type, instrument, currency);
        return jdbc.queryForObject("""
                SELECT id FROM accounts WHERE owner_id = ? AND account_type = CAST(? AS account_type)
                  AND instrument_id IS NOT DISTINCT FROM ? AND currency IS NOT DISTINCT FROM ?
                """, UUID.class, owner, type, instrument, currency);
    }

    private void transfer(UUID from, UUID to, long amount) {
        UUID entry = UUID.randomUUID();
        jdbc.update("INSERT INTO journal_entries VALUES (?, 'INVESTMENT', ?, ?, now())", entry, entry,
                "test:" + entry);
        jdbc.update("INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, ?, now())",
                entry, from, -amount);
        jdbc.update("INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, ?, now())",
                entry, to, amount);
        jdbc.update("UPDATE accounts SET balance_minor = balance_minor - ? WHERE id = ?", amount, from);
        jdbc.update("UPDATE accounts SET balance_minor = balance_minor + ? WHERE id = ?", amount, to);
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
