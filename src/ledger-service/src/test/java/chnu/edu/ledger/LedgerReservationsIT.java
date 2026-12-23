package chnu.edu.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.atlassian.oai.validator.model.Request;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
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
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** API-INT-01/02 на реальній Ledger DB і Kafka: резервування, звільнення, інваріанти подвійного запису. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LedgerReservationsIT {

    private static final String RESERVATIONS = "/internal/v1/reservations";
    private static final UUID PLATFORM = new UUID(0, 0);
    private static final ObjectMapper JSON = new ObjectMapper();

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

    @AfterEach
    @DisplayName("SRS-NFR-REL-01: after every test the postings sum to zero and balances equal posting sums")
    void ledgerInvariants() {
        assertThat(jdbc.queryForObject("SELECT COALESCE(SUM(amount_minor), 0) FROM postings", Long.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM accounts a
                WHERE a.balance_minor <> (SELECT COALESCE(SUM(p.amount_minor), 0) FROM postings p
                                          WHERE p.account_id = a.id)
                """, Long.class)).isZero();
    }

    @Test
    @DisplayName("SRS-FUN-14: BUY moves price × quantity from CASH to RESERVED_CASH; a repeat returns 200")
    void reserveCashIsIdempotent() throws Exception {
        UUID owner = UUID.randomUUID();
        deposit(owner, 1_000_000);
        UUID orderId = UUID.randomUUID();

        ResponseEntity<String> created = post(orderId, owner, "BUY", 520_000, "service");
        ResponseEntity<String> repeated = post(orderId, owner, "BUY", 520_000, "service");

        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertThat(repeated.getStatusCode().value()).isEqualTo(200);
        JsonNode reservation = JSON.readTree(created.getBody());
        assertThat(reservation.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(reservation.path("amount").asLong()).isEqualTo(520_000);
        assertThat(JSON.readTree(repeated.getBody()).path("id")).isEqualTo(reservation.path("id"));
        assertThat(balance(owner, "CASH")).isEqualTo(480_000);
        assertThat(balance(owner, "RESERVED_CASH")).isEqualTo(520_000);

        JsonNode event = awaitEvent("ReservationCreated", orderId);
        assertThat(event.path("payload").path("amount").asLong()).isEqualTo(520_000);
        assertThat(event.path("eventId").asText()).isNotBlank();
        awaitTrue(() -> jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_outbox WHERE published_at IS NULL", Long.class) == 0);
    }

    @Test
    @DisplayName("SRS-FUN-14, AF-02A: insufficient funds or shares give 422 and change nothing")
    void insufficientFunds() {
        UUID owner = UUID.randomUUID();
        deposit(owner, 100);

        assertThat(post(UUID.randomUUID(), owner, "BUY", 101, "service").getStatusCode().value()).isEqualTo(422);
        assertThat(post(UUID.randomUUID(), UUID.randomUUID(), "SELL", 1, "service").getStatusCode().value())
                .isEqualTo(422);
        assertThat(balance(owner, "CASH")).isEqualTo(100);
    }

    @Test
    @DisplayName("SRS-FUN-14, SRS-FUN-16: SELL reserves shares; release returns them and is idempotent")
    void reserveAndReleaseShares() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID instrument = UUID.randomUUID();
        mintShares(owner, instrument, 10);
        UUID orderId = UUID.randomUUID();

        ResponseEntity<String> reserved = exchange(HttpMethod.POST, RESERVATIONS, body(orderId, owner, instrument,
                "SELL", 4), "service");
        assertThat(reserved.getStatusCode().value()).isEqualTo(201);
        assertThat(shares(owner, instrument, "SHARES")).isEqualTo(6);

        ResponseEntity<String> released = exchange(HttpMethod.DELETE, RESERVATIONS + "/" + orderId, null, "service");
        ResponseEntity<String> again = exchange(HttpMethod.DELETE, RESERVATIONS + "/" + orderId, null, "service");
        assertThat(released.getStatusCode().value()).isEqualTo(200);
        assertThat(JSON.readTree(released.getBody()).path("status").asText()).isEqualTo("RELEASED");
        assertThat(again.getStatusCode().value()).isEqualTo(200);
        assertThat(shares(owner, instrument, "SHARES")).isEqualTo(10);
        assertThat(shares(owner, instrument, "RESERVED_SHARES")).isZero();
        assertThat(exchange(HttpMethod.DELETE, RESERVATIONS + "/" + UUID.randomUUID(), null, "service")
                .getStatusCode().value()).isEqualTo(404);
        awaitEvent("ReservationReleased", orderId);
    }

    @Test
    @DisplayName("SRS-FUN-14, SRS-NFR-DATA-01: concurrent reservations never overdraw the account")
    void concurrentReservations() throws Exception {
        UUID owner = UUID.randomUUID();
        deposit(owner, 1_000);
        ExecutorService pool = Executors.newFixedThreadPool(20);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            calls.add(() -> post(UUID.randomUUID(), owner, "BUY", 100, "service").getStatusCode().value());
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : pool.invokeAll(calls)) {
            statuses.add(future.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(10);
        assertThat(statuses).filteredOn(s -> s == 422).hasSize(30);
        assertThat(balance(owner, "CASH")).isZero();
        assertThat(balance(owner, "RESERVED_CASH")).isEqualTo(1_000);
    }

    @Test
    @DisplayName("SRS-NFR-SEC-01, SRS-NFR-SEC-02, SRS-NFR-SEC-05: 401 without token, 403 for user roles, 400 for bad body")
    void securityAndValidation() {
        UUID owner = UUID.randomUUID();
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        assertThat(rest.exchange(RESERVATIONS, HttpMethod.POST, new HttpEntity<>(body(UUID.randomUUID(), owner,
                UUID.randomUUID(), "BUY", 1), headers), String.class).getStatusCode().value()).isEqualTo(401);
        for (String role : List.of("investor", "issuer", "verifier", "admin")) {
            assertThat(post(UUID.randomUUID(), owner, "BUY", 1, role).getStatusCode().value()).isEqualTo(403);
            assertThat(exchange(HttpMethod.DELETE, RESERVATIONS + "/" + UUID.randomUUID(), null, role)
                    .getStatusCode().value()).isEqualTo(403);
        }
        assertThat(exchange(HttpMethod.POST, RESERVATIONS, "{\"orderId\":\"x\"}", "service").getStatusCode().value())
                .isEqualTo(400);
        assertThat(exchange(HttpMethod.POST, RESERVATIONS, body(UUID.randomUUID(), owner, UUID.randomUUID(), "BUY", 0),
                "service").getStatusCode().value()).isEqualTo(400);
        assertThat(exchange(HttpMethod.DELETE, RESERVATIONS + "/not-a-uuid", null, "service").getStatusCode().value())
                .isEqualTo(400);
    }

    @Test
    @DisplayName("SRS-NFR-REL-01: the database rejects an unbalanced journal entry at commit")
    void unbalancedEntryIsRejectedByTrigger() {
        UUID owner = UUID.randomUUID();
        deposit(owner, 100);
        UUID cash = accountId(owner, "CASH");

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
            UUID entry = UUID.randomUUID();
            jdbc.update("INSERT INTO journal_entries VALUES (?, 'PAYOUT', ?, ?, now())", entry, entry, "x:" + entry);
            jdbc.update("INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, 5, now())",
                    entry, cash);
        })).hasMessageContaining("is not balanced");
    }

    @Test
    @DisplayName("SRS-NFR-DATA-02: the application role cannot update or delete postings and journal entries")
    void journalIsAppendOnly() throws SQLException {
        Properties credentials = new Properties();
        credentials.put("user", TestSupport.APP_USER);
        credentials.put("password", TestSupport.APP_PASSWORD);
        try (Connection connection = DriverManager.getConnection(TestSupport.POSTGRES.getJdbcUrl(), credentials);
             Statement statement = connection.createStatement()) {
            for (String sql : List.of("UPDATE postings SET amount_minor = 1", "DELETE FROM postings",
                    "UPDATE journal_entries SET idempotency_key = 'x'", "DELETE FROM journal_entries")) {
                assertThatThrownBy(() -> statement.executeUpdate(sql)).hasMessageContaining("permission denied");
            }
        }
    }

    private ResponseEntity<String> post(UUID orderId, UUID owner, String side, long amount, String role) {
        return exchange(HttpMethod.POST, RESERVATIONS, body(orderId, owner, UUID.randomUUID(), side, amount), role);
    }

    private static String body(UUID orderId, UUID owner, UUID instrument, String side, long amount) {
        return "{\"orderId\":\"" + orderId + "\",\"ownerId\":\"" + owner + "\",\"instrumentId\":\"" + instrument
                + "\",\"side\":\"" + side + "\",\"amount\":" + amount + "}";
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, String body, String role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token(role));
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        ResponseEntity<String> response = rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
        Map<String, List<String>> responseHeaders = new HashMap<>(response.getHeaders());
        OpenApiContract.assertResponseMatches(Request.Method.valueOf(method.name()), path,
                response.getStatusCode().value(), response.getHeaders().getContentType() == null ? null
                        : response.getHeaders().getContentType().toString(), response.getBody(), responseHeaders);
        return response;
    }

    /** Поповнення рахунку CASH з клірингового рахунку платформи парою проводок. */
    private void deposit(UUID owner, long amount) {
        transactions.executeWithoutResult(status -> {
            UUID clearing = ensureAccount(PLATFORM, "PLATFORM", "CLEARING", null, "UAH");
            UUID cash = ensureAccount(owner, "INVESTOR", "CASH", null, "UAH");
            transfer(clearing, cash, amount, "INVESTMENT");
        });
    }

    /** Випуск часток з клірингового рахунку часток інструмента (IM-16). */
    private void mintShares(UUID owner, UUID instrument, long quantity) {
        transactions.executeWithoutResult(status -> {
            UUID clearing = ensureAccount(PLATFORM, "PLATFORM", "CLEARING", instrument, null);
            UUID holder = ensureAccount(owner, "INVESTOR", "SHARES", instrument, null);
            transfer(clearing, holder, quantity, "INVESTMENT");
        });
    }

    private UUID ensureAccount(UUID owner, String ownerType, String type, UUID instrument, String currency) {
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

    private void transfer(UUID from, UUID to, long amount, String type) {
        UUID entry = UUID.randomUUID();
        jdbc.update("INSERT INTO journal_entries VALUES (?, CAST(? AS entry_type), ?, ?, now())", entry, type, entry,
                "test:" + entry);
        jdbc.update("INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, ?, now())",
                entry, from, -amount);
        jdbc.update("INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, ?, now())",
                entry, to, amount);
        jdbc.update("UPDATE accounts SET balance_minor = balance_minor - ? WHERE id = ?", amount, from);
        jdbc.update("UPDATE accounts SET balance_minor = balance_minor + ? WHERE id = ?", amount, to);
    }

    private UUID accountId(UUID owner, String type) {
        return jdbc.queryForObject("SELECT id FROM accounts WHERE owner_id = ? AND account_type = CAST(? AS account_type)",
                UUID.class, owner, type);
    }

    private long balance(UUID owner, String type) {
        return jdbc.queryForObject("SELECT balance_minor FROM accounts WHERE owner_id = ? AND currency = 'UAH'"
                + " AND account_type = CAST(? AS account_type)", Long.class, owner, type);
    }

    private long shares(UUID owner, UUID instrument, String type) {
        return jdbc.queryForObject("SELECT balance_minor FROM accounts WHERE owner_id = ? AND instrument_id = ?"
                + " AND account_type = CAST(? AS account_type)", Long.class, owner, instrument, type);
    }

    private JsonNode awaitEvent(String type, UUID orderId) throws IOException {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, TestSupport.KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of("ledger.events"));
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (System.nanoTime() < deadline) {
                for (var record : consumer.poll(Duration.ofMillis(200))) {
                    JsonNode event = JSON.readTree(record.value());
                    if (type.equals(event.path("eventType").asText())
                            && orderId.toString().equals(event.path("payload").path("orderId").asText())) {
                        return event;
                    }
                }
            }
        }
        throw new AssertionError("Event " + type + " for " + orderId + " was not published");
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition").isLessThan(deadline);
            Thread.sleep(50);
        }
    }
}
