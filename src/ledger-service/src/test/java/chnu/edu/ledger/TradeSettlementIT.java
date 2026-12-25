package chnu.edu.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Duration;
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
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.DockerClientFactory;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TradeSettlementIT {

    private static final UUID PLATFORM = new UUID(0, 0);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final KafkaProducer<String, String> PRODUCER = producer();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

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

    @AfterEach
    @DisplayName("SRS-NFR-REL-01: postings of every unit sum to zero and balances equal posting sums")
    void ledgerInvariants() {
        assertThat(jdbc.queryForList("SELECT p.entry_id FROM postings p JOIN accounts a ON a.id = p.account_id"
                + " GROUP BY p.entry_id, a.currency IS NULL HAVING SUM(p.amount_minor) <> 0")).isEmpty();
        assertThat(jdbc.queryForObject("""
                SELECT COUNT(*) FROM accounts a
                WHERE a.balance_minor <> (SELECT COALESCE(SUM(p.amount_minor), 0) FROM postings p
                                          WHERE p.account_id = a.id)
                """, Long.class)).isZero();
    }

    private record Market(UUID instrument, UUID buyer, UUID seller) {
    }

    private Market market(long buyerCash, long sellerShares) {
        Market market = new Market(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        transactions.executeWithoutResult(status -> {
            transfer(account(PLATFORM, "PLATFORM", "CLEARING", null, "UAH"),
                    account(market.buyer(), "INVESTOR", "CASH", null, "UAH"), buyerCash);
            transfer(account(PLATFORM, "PLATFORM", "CLEARING", market.instrument(), null),
                    account(market.seller(), "INVESTOR", "SHARES", market.instrument(), null), sellerShares);
        });
        return market;
    }

    private UUID reserve(Market market, UUID owner, String side, long amount) {
        UUID orderId = UUID.randomUUID();
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(TestSupport.token("service"));
        headers.setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"orderId\":\"" + orderId + "\",\"ownerId\":\"" + owner + "\",\"instrumentId\":\""
                + market.instrument() + "\",\"side\":\"" + side + "\",\"amount\":" + amount + "}";
        ResponseEntity<String> response = rest.exchange("/internal/v1/reservations", HttpMethod.POST,
                new HttpEntity<>(body, headers), String.class);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return orderId;
    }

    private UUID trade(Market market, UUID buyOrder, UUID sellOrder, long price, long buyPrice, long quantity) {
        UUID tradeId = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("instrumentId", market.instrument());
        payload.put("tradeId", tradeId);
        payload.put("buyOrderId", buyOrder);
        payload.put("sellOrderId", sellOrder);
        payload.put("buyerId", market.buyer());
        payload.put("sellerId", market.seller());
        payload.put("priceMinor", price);
        payload.put("buyPriceMinor", buyPrice);
        payload.put("quantity", quantity);
        payload.put("sequence", 1);
        publish(market, UUID.randomUUID(), "TradeExecuted", payload);
        return tradeId;
    }

    private void cancelled(Market market, UUID orderId, UUID owner, long quantity) {
        publish(market, UUID.randomUUID(), "OrderCancelled", Map.of("instrumentId", market.instrument(),
                "orderId", orderId, "ownerId", owner, "cancelledQuantity", quantity, "reason", "OWNER_REQUEST"));
    }

    private void publish(Market market, UUID eventId, String type, Map<String, Object> payload) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("schemaVersion", 1);
        envelope.put("eventType", type);
        envelope.put("instrumentId", market.instrument());
        envelope.put("payload", payload);
        try {
            PRODUCER.send(new ProducerRecord<>("matching.events", market.instrument().toString(),
                    JSON.writeValueAsString(envelope))).get();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private long money(UUID owner, String type) {
        List<Long> values = jdbc.queryForList("SELECT balance_minor FROM accounts WHERE owner_id = ?"
                + " AND currency = 'UAH' AND account_type = CAST(? AS account_type)", Long.class, owner, type);
        return values.isEmpty() ? 0 : values.get(0);
    }

    private long shares(UUID owner, UUID instrument, String type) {
        List<Long> values = jdbc.queryForList("SELECT balance_minor FROM accounts WHERE owner_id = ?"
                + " AND instrument_id = ? AND account_type = CAST(? AS account_type)", Long.class, owner, instrument,
                type);
        return values.isEmpty() ? 0 : values.get(0);
    }

    private String reservationStatus(UUID orderId) {
        return jdbc.queryForObject("SELECT status::text FROM reservations WHERE order_id = ?", String.class, orderId);
    }

    private boolean settled(UUID tradeId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM ledger_outbox WHERE aggregate_id = ?"
                + " AND event_type = 'TradeSettled'", Long.class, tradeId) == 1;
    }

    @Test
    @DisplayName("UC-02 step 7, SRS-FUN-13: delivery versus payment in one entry with the price improvement refunded")
    void deliveryVersusPayment() throws Exception {
        Market market = market(520_000, 10);
        UUID buy = reserve(market, market.buyer(), "BUY", 520_000);
        UUID sell = reserve(market, market.seller(), "SELL", 10);

        UUID tradeId = trade(market, buy, sell, 50_000, 52_000, 10);
        await(() -> settled(tradeId));

        assertThat(money(market.buyer(), "CASH")).isEqualTo(20_000);
        assertThat(money(market.buyer(), "RESERVED_CASH")).isZero();
        assertThat(shares(market.buyer(), market.instrument(), "SHARES")).isEqualTo(10);
        assertThat(money(market.seller(), "CASH")).isEqualTo(500_000);
        assertThat(shares(market.seller(), market.instrument(), "RESERVED_SHARES")).isZero();
        assertThat(reservationStatus(buy)).isEqualTo("CONSUMED");
        assertThat(reservationStatus(sell)).isEqualTo("CONSUMED");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM postings p JOIN journal_entries e ON e.id = p.entry_id"
                + " WHERE e.reference_id = ? AND e.entry_type = 'TRADE_SETTLEMENT'", Long.class, tradeId))
                .isEqualTo(5);
        JsonNode event = JSON.readTree(jdbc.queryForObject("SELECT payload::text FROM ledger_outbox"
                + " WHERE aggregate_id = ?", String.class, tradeId));
        assertThat(event.path("priceImprovementMinor").asLong()).isEqualTo(20_000);
        assertThat(event.path("sellerId").asString()).isEqualTo(market.seller().toString());
    }

    @Test
    @DisplayName("AF-02B, SRS-FUN-16: partial fill is settled and the cancelled remainder is released")
    void partialFillThenCancel() throws Exception {
        Market market = market(520_000, 10);
        UUID buy = reserve(market, market.buyer(), "BUY", 520_000);
        UUID sell = reserve(market, market.seller(), "SELL", 10);

        trade(market, buy, sell, 50_000, 52_000, 4);
        cancelled(market, buy, market.buyer(), 6);
        cancelled(market, sell, market.seller(), 6);
        await(() -> "RELEASED".equals(reservationStatus(buy)) && "RELEASED".equals(reservationStatus(sell)));

        assertThat(money(market.buyer(), "CASH")).isEqualTo(8_000 + 312_000);
        assertThat(money(market.buyer(), "RESERVED_CASH")).isZero();
        assertThat(shares(market.buyer(), market.instrument(), "SHARES")).isEqualTo(4);
        assertThat(money(market.seller(), "CASH")).isEqualTo(200_000);
        assertThat(shares(market.seller(), market.instrument(), "SHARES")).isEqualTo(6);
        assertThat(shares(market.seller(), market.instrument(), "RESERVED_SHARES")).isZero();
    }

    @Test
    @DisplayName("SRS-NFR-REL-02: 10 % duplicated trade messages change nothing (0 duplicated operations)")
    void duplicatedTrades() throws Exception {
        Market market = market(1_000_000, 20);
        UUID buy = reserve(market, market.buyer(), "BUY", 1_000_000);
        UUID sell = reserve(market, market.seller(), "SELL", 20);

        UUID last = null;
        for (int i = 0; i < 20; i++) {
            UUID tradeId = UUID.randomUUID();
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("instrumentId", market.instrument());
            payload.put("tradeId", tradeId);
            payload.put("buyOrderId", buy);
            payload.put("sellOrderId", sell);
            payload.put("priceMinor", 50_000);
            payload.put("buyPriceMinor", 50_000);
            payload.put("quantity", 1);
            int copies = i % 10 == 0 ? 2 : 1;
            for (int copy = 0; copy < copies; copy++) {
                publish(market, UUID.randomUUID(), "TradeExecuted", payload);
            }
            last = tradeId;
        }
        UUID lastTrade = last;
        await(() -> settled(lastTrade));
        Thread.sleep(500);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM journal_entries e JOIN postings p ON p.entry_id = e.id"
                + " JOIN accounts a ON a.id = p.account_id WHERE e.entry_type = 'TRADE_SETTLEMENT'"
                + " AND a.owner_id = ? AND a.account_type = 'SHARES'", Long.class, market.buyer())).isEqualTo(20);
        assertThat(shares(market.buyer(), market.instrument(), "SHARES")).isEqualTo(20);
        assertThat(money(market.seller(), "CASH")).isEqualTo(1_000_000);
        assertThat(reservationStatus(buy)).isEqualTo("CONSUMED");
    }

    @Test
    @DisplayName("SRS-FUN-13, SRS-FUN-14: a trade without reservations leaves no partial state; later trades settle")
    void tradeWithoutReservation() throws Exception {
        Market market = market(100_000, 2);
        UUID buy = reserve(market, market.buyer(), "BUY", 100_000);
        UUID sell = reserve(market, market.seller(), "SELL", 2);

        UUID orphan = trade(market, UUID.randomUUID(), sell, 50_000, 50_000, 1);
        UUID oversized = trade(market, buy, sell, 50_000, 50_000, 3);
        UUID valid = trade(market, buy, sell, 50_000, 50_000, 2);
        await(() -> settled(valid));

        assertThat(settled(orphan)).isFalse();
        assertThat(settled(oversized)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM journal_entries WHERE reference_id IN (?, ?)",
                Long.class, orphan, oversized)).isZero();
        assertThat(shares(market.buyer(), market.instrument(), "SHARES")).isEqualTo(2);
        assertThat(money(market.seller(), "CASH")).isEqualTo(100_000);
    }

    @Test
    @DisplayName("EF-02C: Ledger DB fails during settlement; the trade is retried and settled exactly once")
    void databaseFailureDuringSettlement() throws Exception {
        Market market = market(100_000, 2);
        UUID buy = reserve(market, market.buyer(), "BUY", 100_000);
        UUID sell = reserve(market, market.seller(), "SELL", 2);
        var docker = DockerClientFactory.instance().client();

        docker.pauseContainerCmd(TestSupport.POSTGRES.getContainerId()).exec();
        UUID tradeId;
        try {
            tradeId = trade(market, buy, sell, 50_000, 50_000, 2);
            Thread.sleep(4_000);
        } finally {
            docker.unpauseContainerCmd(TestSupport.POSTGRES.getContainerId()).exec();
        }

        await(() -> settled(tradeId));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM journal_entries WHERE reference_id = ?", Long.class,
                tradeId)).isEqualTo(1);
        assertThat(shares(market.buyer(), market.instrument(), "SHARES")).isEqualTo(2);
        assertThat(reservationStatus(buy)).isEqualTo("CONSUMED");
    }

    @Test
    @DisplayName("Engine rejection of an invalid order releases its reservation; a cancel-command rejection does not")
    void rejectedOrders() throws Exception {
        Market market = market(100_000, 1);
        UUID invalid = reserve(market, market.buyer(), "BUY", 50_000);
        UUID active = reserve(market, market.buyer(), "BUY", 50_000);

        publish(market, UUID.randomUUID(), "OrderRejected", Map.of("instrumentId", market.instrument(),
                "orderId", active, "ownerId", market.buyer(), "reason", "ORDER_NOT_ACTIVE"));
        publish(market, UUID.randomUUID(), "OrderRejected", Map.of("instrumentId", market.instrument(),
                "orderId", invalid, "ownerId", market.buyer(), "reason", "INVALID_PRICE"));
        await(() -> "RELEASED".equals(reservationStatus(invalid)));

        assertThat(reservationStatus(active)).isEqualTo("ACTIVE");
        assertThat(money(market.buyer(), "CASH")).isEqualTo(50_000);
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
        long deadline = System.nanoTime() + TIMEOUT.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met within %s", TIMEOUT).isLessThan(deadline);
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
