package chnu.edu.system;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

class InvestmentSagaSystemTest {

    private static final Platform PLATFORM = Platform.INSTANCE;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final long SHARE_PRICE = 50_000;
    private static final long AMOUNT = 250_000;
    private static final Duration SETTLE = Duration.ofSeconds(30);

    private final Set<UUID> campaigns = new HashSet<>();

    @BeforeEach
    void healthyProvider() throws Exception {
        faults(false, false, false);
    }

    @AfterEach
    @DisplayName("DoD M5.3: postings sum to zero per unit and the Redis remaining equals target minus held amounts")
    void consistency() throws Exception {
        faults(false, false, false);
        assertThat(PLATFORM.ledgerDb.isRunning()).isTrue();
        await("ledger postings balanced", () -> queryLong(PLATFORM.ledgerDb, """
                SELECT COUNT(*) FROM (SELECT 1 FROM postings p JOIN accounts a ON a.id = p.account_id
                                      GROUP BY p.entry_id, a.currency IS NULL
                                      HAVING SUM(p.amount_minor) <> 0) unbalanced
                """) == 0, Duration.ofSeconds(5));
        for (UUID campaignId : campaigns) {
            await("remaining of " + campaignId + " consistent", () -> {
                long target = queryLong(PLATFORM.campaignDb,
                        "SELECT target_amount_minor FROM campaigns WHERE id = '" + campaignId + "'");
                long held = queryLong(PLATFORM.campaignDb, "SELECT COALESCE(SUM(amount_minor), 0) FROM investments"
                        + " WHERE campaign_id = '" + campaignId + "'"
                        + " AND status IN ('RESERVED', 'PAYMENT_PENDING', 'CONFIRMED')");
                Long remaining = remaining(campaignId);
                return remaining == null || remaining == target - held;
            }, SETTLE);
        }
    }

    @Test
    @DisplayName("UC-01 Happy Path: reserve, pay on the provider page, escrow postings, campaign goes to ESCROW")
    void happyPath() throws Exception {
        UUID campaignId = fundraising(AMOUNT);
        UUID investor = UUID.randomUUID();

        HttpResponse<String> created = invest(campaignId, investor, "happy-" + UUID.randomUUID(), AMOUNT);
        assertThat(created.statusCode()).isEqualTo(201);
        UUID investmentId = UUID.fromString(JSON.readTree(created.body()).path("id").asText());

        JsonNode pending = awaitStatus(investmentId, investor, "PAYMENT_PENDING", SETTLE);
        assertThat(pay(pending.path("paymentUrl").asText(), "confirm")).isEqualTo(200);
        JsonNode confirmed = awaitStatus(investmentId, investor, "CONFIRMED", SETTLE);

        assertThat(confirmed.path("shares").asLong()).isEqualTo(AMOUNT / SHARE_PRICE);
        assertThat(escrowBalance(campaignId)).isEqualTo(AMOUNT);
        assertThat(sagaStatus(investmentId)).isEqualTo("COMPLETED");
        await("campaign in ESCROW", () -> "ESCROW".equals(campaignStatus(campaignId)), SETTLE);
        assertThat(remaining(campaignId)).isZero();
    }

    @Test
    @DisplayName("AF-01A, AF-01B: non-multiple and excessive amounts are rejected without side effects")
    void businessValidation() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();

        HttpResponse<String> notMultiple = invest(campaignId, investor, "af01a-" + UUID.randomUUID(), 260_000);
        HttpResponse<String> tooMuch = invest(campaignId, investor, "af01b-" + UUID.randomUUID(), 1_050_000);

        assertThat(notMultiple.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(notMultiple.body()).path("type").asText()).endsWith("/amount-not-multiple");
        assertThat(tooMuch.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(tooMuch.body()).path("type").asText()).endsWith("/insufficient-remaining");
        assertThat(queryLong(PLATFORM.campaignDb,
                "SELECT COUNT(*) FROM investments WHERE campaign_id = '" + campaignId + "'")).isZero();
    }

    @Test
    @DisplayName("AF-01C, SRS-FUN-05: the investor declines on the provider page; the reservation is released")
    void investorDeclines() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        UUID investmentId = investAndAwaitPending(campaignId, investor);

        assertThat(pay(paymentUrl(investmentId, investor), "decline")).isEqualTo(200);

        awaitStatus(investmentId, investor, "FAILED", SETTLE);
        assertThat(sagaStatus(investmentId)).isEqualTo("COMPENSATED");
        await("remaining restored", () -> remaining(campaignId) == 1_000_000, SETTLE);
    }

    @Test
    @DisplayName("EF-01A, SRS-NFR-REL-06: the provider answers 503; after three attempts the investment fails")
    void providerUnavailable() throws Exception {
        faults(true, false, false);
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();

        HttpResponse<String> created = invest(campaignId, investor, "ef01a-" + UUID.randomUUID(), AMOUNT);
        UUID investmentId = UUID.fromString(JSON.readTree(created.body()).path("id").asText());

        awaitStatus(investmentId, investor, "FAILED", SETTLE);
        assertThat(queryLong(PLATFORM.ledgerDb, "SELECT attempts FROM saga_instances WHERE business_key = '"
                + investmentId + "'")).isEqualTo(3);
        await("remaining restored", () -> remaining(campaignId) == 1_000_000, SETTLE);
    }

    @Test
    @DisplayName("EF-01B: the webhook is lost; after the deadline the status query confirms the payment")
    void lostWebhook() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        UUID investmentId = investAndAwaitPending(campaignId, investor);
        faults(false, true, false);

        assertThat(pay(paymentUrl(investmentId, investor), "confirm")).isEqualTo(200);

        awaitStatus(investmentId, investor, "CONFIRMED", SETTLE);
        assertThat(escrowBalance(campaignId)).isEqualTo(AMOUNT);
    }

    @Test
    @DisplayName("EF-01B, step 5: payment completed after compensation is refunded")
    void latePaymentRefunded() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        UUID investmentId = investAndAwaitPending(campaignId, investor);
        String paymentUrl = paymentUrl(investmentId, investor);
        faults(false, false, true);

        awaitStatus(investmentId, investor, "FAILED", SETTLE);
        assertThat(pay(paymentUrl, "confirm")).isEqualTo(200);

        await("saga refunded", () -> "REFUNDED".equals(sagaStatus(investmentId)), SETTLE);
        assertThat(providerStatus(investmentId)).isEqualTo("REFUNDED");
        assertThat(escrowBalance(campaignId)).isZero();
        assertThat(investment(investmentId, investor).path("status").asText()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("EF-01C: Campaign DB is unavailable; 503 with Retry-After, the retry with the same key succeeds")
    void campaignDatabaseDown() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        String key = "ef01c-" + UUID.randomUUID();
        remainingAfterFirstUse(campaignId);

        PLATFORM.pause(PLATFORM.campaignDb);
        HttpResponse<String> unavailable;
        try {
            unavailable = invest(campaignId, investor, key, AMOUNT);
        } finally {
            PLATFORM.unpause(PLATFORM.campaignDb);
        }

        assertThat(unavailable.statusCode()).isEqualTo(503);
        assertThat(unavailable.headers().firstValue("Retry-After")).isPresent();
        assertThat(remaining(campaignId)).isEqualTo(1_000_000);
        HttpResponse<String> retried = invest(campaignId, investor, key, AMOUNT);
        assertThat(retried.statusCode()).isEqualTo(201);
        UUID investmentId = UUID.fromString(JSON.readTree(retried.body()).path("id").asText());
        awaitStatus(investmentId, investor, "PAYMENT_PENDING", SETTLE);
    }

    @Test
    @DisplayName("EF-01D: Ledger DB fails while the webhook arrives; the provider retries and the payment is confirmed")
    void ledgerDatabaseDown() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        UUID investmentId = investAndAwaitPending(campaignId, investor);

        PLATFORM.pause(PLATFORM.ledgerDb);
        try {
            assertThat(pay(paymentUrl(investmentId, investor), "confirm")).isEqualTo(200);
            Thread.sleep(6_000);
        } finally {
            PLATFORM.unpause(PLATFORM.ledgerDb);
        }

        awaitStatus(investmentId, investor, "CONFIRMED", SETTLE);
        assertThat(queryLong(PLATFORM.ledgerDb, "SELECT COUNT(*) FROM journal_entries WHERE reference_id = '"
                + investmentId + "'")).isEqualTo(1);
    }

    @Test
    @DisplayName("SRS-NFR-REL-03: Ledger is killed during the saga; after restart the state converges within 30 s")
    void ledgerKilled() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        UUID investmentId = investAndAwaitPending(campaignId, investor);

        PLATFORM.ledger.kill();
        assertThat(pay(paymentUrl(investmentId, investor), "confirm")).isEqualTo(200);
        Thread.sleep(2_000);
        PLATFORM.ledger.start();
        Instant restarted = Instant.now();

        awaitStatus(investmentId, investor, "CONFIRMED", SETTLE);
        Duration converged = Duration.between(restarted, Instant.now());
        record("ledger-service", converged);
        assertThat(converged).isLessThanOrEqualTo(SETTLE);
        assertThat(escrowBalance(campaignId)).isEqualTo(AMOUNT);
    }

    @Test
    @DisplayName("SRS-NFR-REL-03: Campaign Service is killed during the saga; after restart it catches up within 30 s")
    void campaignKilled() throws Exception {
        UUID campaignId = fundraising(1_000_000);
        UUID investor = UUID.randomUUID();
        UUID investmentId = investAndAwaitPending(campaignId, investor);
        String paymentUrl = paymentUrl(investmentId, investor);

        PLATFORM.campaign.kill();
        assertThat(pay(paymentUrl, "confirm")).isEqualTo(200);
        await("ledger completed the saga", () -> "COMPLETED".equals(sagaStatus(investmentId)), SETTLE);
        PLATFORM.campaign.start();
        Instant restarted = Instant.now();

        awaitStatus(investmentId, investor, "CONFIRMED", SETTLE);
        Duration converged = Duration.between(restarted, Instant.now());
        record("campaign-service", converged);
        assertThat(converged).isLessThanOrEqualTo(SETTLE);
    }

    private static void record(String service, Duration converged) throws IOException {
        Path file = Path.of(System.getProperty("logs.dir"), "rel03-convergence.csv");
        Files.createDirectories(file.getParent());
        if (Files.notExists(file)) {
            Files.writeString(file, "timestamp,killed_service,convergence_ms\n");
        }
        Files.writeString(file, Instant.now() + "," + service + "," + converged.toMillis() + "\n",
                StandardOpenOption.APPEND);
    }

    private UUID fundraising(long target) throws SQLException {
        UUID issuer = UUID.randomUUID();
        UUID campaignId = UUID.randomUUID();
        try (Connection db = connect(PLATFORM.campaignDb)) {
            db.setAutoCommit(false);
            update(db, "INSERT INTO issuers (id, user_id, legal_name, region_code, industry_code, founded_on,"
                    + " created_at, updated_at) VALUES (?, ?, 'ФГ Колос', 'UA-73', '01.11', DATE '2018-03-01',"
                    + " now(), now())", issuer, UUID.randomUUID());
            update(db, "INSERT INTO campaigns (id, issuer_id, title, contract_type, status, target_amount_minor,"
                    + " share_price_minor, total_shares, currency, funding_deadline, created_at, updated_at)"
                    + " VALUES (?, ?, 'Пшениця 2027', 'FORWARD', 'DRAFT', ?, ?, ?, 'UAH',"
                    + " now() + interval '30 days', now(), now())",
                    campaignId, issuer, target, SHARE_PRICE, target / SHARE_PRICE);
            update(db, "INSERT INTO work_stages (id, campaign_id, seq, title, tranche_bp, status)"
                    + " VALUES (?, ?, 1, 'Посів', 3000, 'PENDING')", UUID.randomUUID(), campaignId);
            update(db, "INSERT INTO work_stages (id, campaign_id, seq, title, tranche_bp, status)"
                    + " VALUES (?, ?, 2, 'Збір урожаю', 7000, 'PENDING')", UUID.randomUUID(), campaignId);
            update(db, "UPDATE campaigns SET status = 'FUNDRAISING' WHERE id = ?", campaignId);
            db.commit();
        }
        campaigns.add(campaignId);
        return campaignId;
    }

    private void remainingAfterFirstUse(UUID campaignId) throws Exception {
        HttpResponse<String> probe = invest(campaignId, UUID.randomUUID(), "probe-" + UUID.randomUUID(), 1_050_000);
        assertThat(probe.statusCode()).isEqualTo(422);
        assertThat(remaining(campaignId)).isEqualTo(1_000_000);
    }

    private UUID investAndAwaitPending(UUID campaignId, UUID investor) throws Exception {
        HttpResponse<String> created = invest(campaignId, investor, "inv-" + UUID.randomUUID(), AMOUNT);
        assertThat(created.statusCode()).isEqualTo(201);
        UUID investmentId = UUID.fromString(JSON.readTree(created.body()).path("id").asText());
        awaitStatus(investmentId, investor, "PAYMENT_PENDING", SETTLE);
        return investmentId;
    }

    private HttpResponse<String> invest(UUID campaignId, UUID investor, String key, long amount) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM.campaign.url() + "/api/v1/campaigns/"
                        + campaignId + "/investments"))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + PLATFORM.token(investor, "investor", "campaign-service"))
                .header("Idempotency-Key", key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"amountMinor\": " + amount + "}"))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode investment(UUID investmentId, UUID investor) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM.campaign.url() + "/api/v1/investments/"
                        + investmentId))
                .timeout(Duration.ofSeconds(5))
                .header("Authorization", "Bearer " + PLATFORM.token(investor, "investor", "campaign-service"))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        return response.statusCode() == 200 ? JSON.readTree(response.body()) : JSON.createObjectNode();
    }

    private String paymentUrl(UUID investmentId, UUID investor) throws Exception {
        return investment(investmentId, investor).path("paymentUrl").asText();
    }

    private JsonNode awaitStatus(UUID investmentId, UUID investor, String status, Duration timeout)
            throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        JsonNode current = JSON.createObjectNode();
        while (System.nanoTime() < deadline) {
            try {
                current = investment(investmentId, investor);
            } catch (IOException e) {
                current = JSON.createObjectNode();
            }
            if (status.equals(current.path("status").asText())) {
                return current;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Investment " + investmentId + " did not reach " + status + ", last: " + current);
    }

    private int pay(String paymentUrl, String action) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(paymentUrl + "/" + action))
                .timeout(Duration.ofSeconds(5)).POST(HttpRequest.BodyPublishers.noBody()).build();
        return HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private String providerStatus(UUID investmentId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM.psp.url() + "/payments/" + investmentId))
                .header("X-Api-Key", Platform.PSP_API_KEY).timeout(Duration.ofSeconds(5)).build();
        return JSON.readTree(HTTP.send(request, HttpResponse.BodyHandlers.ofString()).body()).path("status").asText();
    }

    private void faults(boolean createFailure, boolean dropWebhooks, boolean ignoreCancel) throws Exception {
        String body = """
                {"createDelay": "PT0S", "createFailure": %s, "dropWebhooks": %s, "ignoreCancel": %s}
                """.formatted(createFailure, dropWebhooks, ignoreCancel);
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM.psp.url() + "/admin/faults"))
                .header("Content-Type", "application/json").timeout(Duration.ofSeconds(5))
                .PUT(HttpRequest.BodyPublishers.ofString(body)).build();
        assertThat(HTTP.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(200);
    }

    private Long remaining(UUID campaignId) throws Exception {
        String value = PLATFORM.redis.execInContainer("redis-cli", "GET", "campaign:" + campaignId + ":remaining")
                .getStdout().trim();
        return value.isEmpty() ? null : Long.parseLong(value);
    }

    private long escrowBalance(UUID campaignId) throws SQLException {
        return queryLong(PLATFORM.ledgerDb, "SELECT COALESCE(SUM(balance_minor), 0) FROM accounts"
                + " WHERE owner_id = '" + campaignId + "' AND account_type = 'ESCROW'");
    }

    private String sagaStatus(UUID investmentId) {
        try {
            return queryString(PLATFORM.ledgerDb,
                    "SELECT status::text FROM saga_instances WHERE business_key = '" + investmentId + "'");
        } catch (SQLException e) {
            return null;
        }
    }

    private String campaignStatus(UUID campaignId) {
        try {
            return queryString(PLATFORM.campaignDb,
                    "SELECT status::text FROM campaigns WHERE id = '" + campaignId + "'");
        } catch (SQLException e) {
            return null;
        }
    }

    private static Connection connect(PostgreSQLContainer<?> db) throws SQLException {
        return DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    }

    private static void update(Connection db, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.executeUpdate();
        }
    }

    private static long queryLong(PostgreSQLContainer<?> db, String sql) throws SQLException {
        String value = queryString(db, sql);
        return value == null ? 0 : Long.parseLong(value);
    }

    private static String queryString(PostgreSQLContainer<?> db, String sql) throws SQLException {
        try (Connection connection = connect(db);
             ResultSet rs = connection.createStatement().executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private interface Check {
        boolean holds() throws Exception;
    }

    private static void await(String what, Check check, Duration timeout) throws Exception {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (!check.holds()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(what + " not reached within " + timeout);
            }
            Thread.sleep(200);
        }
    }
}
