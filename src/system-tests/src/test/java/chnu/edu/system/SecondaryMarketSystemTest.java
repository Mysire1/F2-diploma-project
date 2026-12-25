package chnu.edu.system;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

class SecondaryMarketSystemTest {

    private static final Platform PLATFORM = Platform.INSTANCE;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private static final UUID PLATFORM_ID = new UUID(0, 0);
    private static final Duration SETTLE = Duration.ofSeconds(30);

    @AfterEach
    @DisplayName("Postings sum to zero per unit; no reservation is left with a negative remainder")
    void consistency() throws Exception {
        await("ledger postings balanced", () -> queryLong("""
                SELECT COUNT(*) FROM (SELECT 1 FROM postings p JOIN accounts a ON a.id = p.account_id
                                      GROUP BY p.entry_id, a.currency IS NULL
                                      HAVING SUM(p.amount_minor) <> 0) unbalanced
                """) == 0);
        assertThat(queryLong("SELECT COUNT(*) FROM accounts WHERE account_type <> 'CLEARING'"
                + " AND balance_minor < 0")).isZero();
    }

    private record Market(UUID instrument, UUID buyer, UUID seller) {
    }

    private Market market(long buyerCash, long sellerShares) throws SQLException {
        Market market = new Market(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        try (Connection db = connect()) {
            db.setAutoCommit(false);
            transfer(db, account(db, PLATFORM_ID, "PLATFORM", "CLEARING", null, "UAH"),
                    account(db, market.buyer(), "INVESTOR", "CASH", null, "UAH"), buyerCash);
            transfer(db, account(db, PLATFORM_ID, "PLATFORM", "CLEARING", market.instrument(), null),
                    account(db, market.seller(), "INVESTOR", "SHARES", market.instrument(), null), sellerShares);
            db.commit();
        }
        return market;
    }

    @Test
    @DisplayName("UC-02 Happy Path, SRS-FUN-13: limit orders match and settle delivery versus payment")
    void happyPath() throws Exception {
        Market market = market(1_000_000, 10);

        HttpResponse<String> sell = order(market, market.seller(), "SELL", 50_000, 10);
        HttpResponse<String> buy = order(market, market.buyer(), "BUY", 52_000, 10);

        assertThat(sell.statusCode()).isEqualTo(202);
        assertThat(buy.statusCode()).isEqualTo(202);
        UUID buyOrder = orderId(buy);
        await("trade settled", () -> "CONSUMED".equals(reservation(buyOrder)));
        assertThat(money(market.buyer())).isEqualTo(1_000_000 - 500_000);
        assertThat(shares(market.buyer(), market.instrument())).isEqualTo(10);
        assertThat(money(market.seller())).isEqualTo(500_000);
        assertThat(shares(market.seller(), market.instrument())).isZero();
        assertThat(reservation(orderId(sell))).isEqualTo("CONSUMED");
    }

    @Test
    @DisplayName("AF-02A, SRS-FUN-14: insufficient cash gives 422 and nothing is reserved")
    void insufficientFunds() throws Exception {
        Market market = market(100_000, 10);

        HttpResponse<String> buy = order(market, market.buyer(), "BUY", 52_000, 10);

        assertThat(buy.statusCode()).isEqualTo(422);
        assertThat(JSON.readTree(buy.body()).path("type").asText()).endsWith("/insufficient-funds");
        assertThat(money(market.buyer())).isEqualTo(100_000);
        assertThat(queryLong("SELECT COUNT(*) FROM reservations r JOIN accounts a ON a.id = r.account_id"
                + " WHERE a.owner_id = '" + market.buyer() + "'")).isZero();
    }

    @Test
    @DisplayName("AF-02B, SRS-FUN-16: partial fill is settled, the cancelled remainder is released")
    void partialFillCancelled() throws Exception {
        Market market = market(520_000, 4);
        order(market, market.seller(), "SELL", 50_000, 4);
        UUID buyOrder = orderId(order(market, market.buyer(), "BUY", 52_000, 10));

        HttpResponse<String> cancelled = cancel(market, market.buyer(), buyOrder);

        assertThat(cancelled.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(cancelled.body()).path("status").asText()).isEqualTo("CANCELLED");
        await("remainder released", () -> "RELEASED".equals(reservation(buyOrder)));
        assertThat(money(market.buyer())).isEqualTo(520_000 - 200_000);
        assertThat(shares(market.buyer(), market.instrument())).isEqualTo(4);
        assertThat(money(market.seller())).isEqualTo(200_000);
    }

    @Test
    @DisplayName("EF-02A, SRS-NFR-REL-06: Ledger is down; the order is refused with 503 and Retry-After")
    void ledgerDown() throws Exception {
        Market market = market(520_000, 1);
        PLATFORM.ledger.kill();
        HttpResponse<String> buy;
        try {
            buy = order(market, market.buyer(), "BUY", 52_000, 10);
        } finally {
            PLATFORM.ledger.start();
        }

        assertThat(buy.statusCode()).isEqualTo(503);
        assertThat(buy.headers().firstValue("Retry-After")).isPresent();
        assertThat(money(market.buyer())).isEqualTo(520_000);
    }

    @Test
    @DisplayName("EF-02D, SRS-NFR-REL-04: the engine is killed; after restart the restored book matches new orders")
    void engineRestarted() throws Exception {
        Market market = market(520_000, 10);
        UUID sellOrder = orderId(order(market, market.seller(), "SELL", 50_000, 10));

        PLATFORM.matching.kill();
        PLATFORM.matching.start();
        UUID buyOrder = orderId(awaitAccepted(market, market.buyer(), "BUY", 52_000, 10));

        await("trade settled after restart", () -> "CONSUMED".equals(reservation(buyOrder)));
        assertThat(reservation(sellOrder)).isEqualTo("CONSUMED");
        assertThat(shares(market.buyer(), market.instrument())).isEqualTo(10);
        assertThat(money(market.seller())).isEqualTo(500_000);
    }

    private HttpResponse<String> awaitAccepted(Market market, UUID owner, String side, long price, long quantity)
            throws Exception {
        String key = "order-" + UUID.randomUUID();
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        HttpResponse<String> response;
        do {
            response = order(market, owner, side, price, quantity, key);
            if (response.statusCode() == 202) {
                return response;
            }
            Thread.sleep(500);
        } while (System.nanoTime() < deadline);
        throw new AssertionError("Order was not accepted after restart: " + response.statusCode());
    }

    private HttpResponse<String> order(Market market, UUID owner, String side, long price, long quantity)
            throws Exception {
        return order(market, owner, side, price, quantity, "order-" + UUID.randomUUID());
    }

    private HttpResponse<String> order(Market market, UUID owner, String side, long price, long quantity, String key)
            throws Exception {
        String body = "{\"side\":\"" + side + "\",\"type\":\"LIMIT\",\"priceMinor\":" + price + ",\"quantity\":"
                + quantity + "}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM.matching.url() + "/api/v1/instruments/"
                        + market.instrument() + "/orders"))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + PLATFORM.token(owner, "investor", "matching-engine"))
                .header("Idempotency-Key", key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> cancel(Market market, UUID owner, UUID orderId) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(PLATFORM.matching.url() + "/api/v1/instruments/"
                        + market.instrument() + "/orders/" + orderId))
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", "Bearer " + PLATFORM.token(owner, "investor", "matching-engine"))
                .DELETE()
                .build();
        return HTTP.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static UUID orderId(HttpResponse<String> response) throws Exception {
        JsonNode order = JSON.readTree(response.body());
        return UUID.fromString(order.path("orderId").asText(order.path("id").asText()));
    }

    private static String reservation(UUID orderId) throws SQLException {
        return queryString("SELECT status::text FROM reservations WHERE order_id = '" + orderId + "'");
    }

    private static long money(UUID owner) throws SQLException {
        return queryLong("SELECT COALESCE(SUM(balance_minor), 0) FROM accounts WHERE owner_id = '" + owner
                + "' AND account_type = 'CASH'");
    }

    private static long shares(UUID owner, UUID instrument) throws SQLException {
        return queryLong("SELECT COALESCE(SUM(balance_minor), 0) FROM accounts WHERE owner_id = '" + owner
                + "' AND instrument_id = '" + instrument + "' AND account_type = 'SHARES'");
    }

    private static UUID account(Connection db, UUID owner, String ownerType, String type, UUID instrument,
                                String currency) throws SQLException {
        try (PreparedStatement insert = db.prepareStatement("""
                INSERT INTO accounts (id, owner_id, owner_type, account_type, instrument_id, currency, balance_minor,
                                      created_at)
                VALUES (?, ?, CAST(? AS owner_type), CAST(? AS account_type), ?, ?, 0, now())
                ON CONFLICT ON CONSTRAINT accounts_owner_type_currency_instrument_uk DO NOTHING
                """)) {
            insert.setObject(1, UUID.randomUUID());
            insert.setObject(2, owner);
            insert.setString(3, ownerType);
            insert.setString(4, type);
            insert.setObject(5, instrument);
            insert.setString(6, currency);
            insert.executeUpdate();
        }
        try (PreparedStatement select = db.prepareStatement("""
                SELECT id FROM accounts WHERE owner_id = ? AND account_type = CAST(? AS account_type)
                  AND instrument_id IS NOT DISTINCT FROM ? AND currency IS NOT DISTINCT FROM ?
                """)) {
            select.setObject(1, owner);
            select.setString(2, type);
            select.setObject(3, instrument);
            select.setString(4, currency);
            try (ResultSet rs = select.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static void transfer(Connection db, UUID from, UUID to, long amount) throws SQLException {
        UUID entry = UUID.randomUUID();
        update(db, "INSERT INTO journal_entries VALUES (?, 'INVESTMENT', ?, ?, now())", entry, entry,
                "seed:" + entry);
        update(db, "INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, ?, now())",
                entry, from, -amount);
        update(db, "INSERT INTO postings (entry_id, account_id, amount_minor, created_at) VALUES (?, ?, ?, now())",
                entry, to, amount);
        update(db, "UPDATE accounts SET balance_minor = balance_minor - ? WHERE id = ?", amount, from);
        update(db, "UPDATE accounts SET balance_minor = balance_minor + ? WHERE id = ?", amount, to);
    }

    private static void update(Connection db, String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            statement.executeUpdate();
        }
    }

    private static Connection connect() throws SQLException {
        PostgreSQLContainer<?> db = PLATFORM.ledgerDb;
        return DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
    }

    private static long queryLong(String sql) throws SQLException {
        String value = queryString(sql);
        return value == null ? 0 : Long.parseLong(value);
    }

    private static String queryString(String sql) throws SQLException {
        try (Connection connection = connect(); ResultSet rs = connection.createStatement().executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private interface Check {
        boolean holds() throws Exception;
    }

    private static void await(String what, Check check) throws Exception {
        long deadline = System.nanoTime() + SETTLE.toNanos();
        while (!check.holds()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError(what + " not reached within " + SETTLE);
            }
            Thread.sleep(200);
        }
    }
}
