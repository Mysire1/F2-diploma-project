package chnu.edu.matching.service.application.order;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.delete;
import static com.github.tomakehurst.wiremock.client.WireMock.deleteRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.common.id.UuidV5;
import chnu.edu.matching.KnownOrder;
import chnu.edu.matching.MatchResult;
import chnu.edu.matching.OrderStatus;
import chnu.edu.matching.OrderType;
import chnu.edu.matching.RestingOrder;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.OrderCancelled;
import chnu.edu.matching.event.OrderRejected;
import chnu.edu.matching.service.adapter.out.ledger.LedgerRestClient;
import chnu.edu.matching.service.application.CommandOutcome;
import chnu.edu.matching.service.application.port.CommandJournal;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/** UC-02: резервування в Ledger, компенсації EF-02A/EF-02B і Circuit Breaker (SRS-NFR-REL-06) на WireMock. */
class OrderServiceLedgerTest {

    private static final UUID OWNER = UUID.fromString("0190a6f2-aaaa-7000-8000-000000000001");
    private static final UUID INSTRUMENT = UUID.fromString("0190a6f2-1111-7000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2027-01-15T10:00:00Z");
    private static final String KEY = "key-0001-aaaa-bbbb";

    private WireMockServer ledgerServer;
    private LedgerRestClient ledger;
    private CircuitBreaker circuitBreaker;
    private final List<EngineCommand> journaled = new ArrayList<>();
    private Consumer<EngineCommand> journalBehaviour = journaled::add;
    private CancelRequests cancels;
    private OrderService service;

    @BeforeEach
    void setUp() {
        ledgerServer = new WireMockServer(wireMockConfig().dynamicPort());
        ledgerServer.start();
        circuitBreaker = CircuitBreaker.of("ledger", CircuitBreakerConfig.custom()
                .slidingWindowSize(20).minimumNumberOfCalls(20).failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(30))
                .recordExceptions(ResourceAccessException.class, HttpServerErrorException.class)
                .build());
        ledger = new LedgerRestClient(ledgerServer.baseUrl(), () -> "service-token", circuitBreaker,
                Duration.ofMillis(50));
        cancels = new CancelRequests();
        CommandJournal journal = (instrumentId, command) -> journalBehaviour.accept(command);
        service = new OrderService(ledger, journal, cancels, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofMillis(300));
    }

    @AfterEach
    void tearDown() {
        ledger.close();
        ledgerServer.stop();
    }

    private static PlaceOrderInput buy(long price, long qty) {
        return new PlaceOrderInput(OWNER, INSTRUMENT, KEY, Side.BUY, OrderType.LIMIT, price, qty);
    }

    @Test
    @DisplayName("SRS-FUN-14: BUY reserves price × quantity with the service token, then writes the command")
    void happyPathReservesAndJournals() {
        ledgerServer.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(201)));

        OrderView view = service.place(buy(52_000, 10));

        UUID orderId = UuidV5.from(OWNER, KEY);
        assertThat(view.id()).isEqualTo(orderId);
        assertThat(view.status()).isEqualTo(OrderStatus.NEW);
        assertThat(view.createdAt()).isEqualTo(NOW);
        ledgerServer.verify(postRequestedFor(urlEqualTo("/internal/v1/reservations"))
                .withHeader("Authorization", equalTo("Bearer service-token"))
                .withRequestBody(equalToJson("{\"orderId\":\"" + orderId + "\",\"ownerId\":\"" + OWNER
                        + "\",\"instrumentId\":\"" + INSTRUMENT + "\",\"side\":\"BUY\",\"amount\":520000}")));
        assertThat(journaled).singleElement().isEqualTo(new PlaceOrder(orderId, OWNER, Side.BUY, OrderType.LIMIT,
                52_000, 10, NOW));
    }

    @Test
    @DisplayName("SRS-FUN-14: SELL reserves shares; repeated request with the same key reuses the orderId")
    void sellReservesSharesAndIsIdempotent() {
        ledgerServer.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(200)));
        PlaceOrderInput sell = new PlaceOrderInput(OWNER, INSTRUMENT, KEY, Side.SELL, OrderType.MARKET, null, 7);

        UUID first = service.place(sell).id();
        UUID second = service.place(sell).id();

        assertThat(first).isEqualTo(second);
        ledgerServer.verify(2, postRequestedFor(urlEqualTo("/internal/v1/reservations"))
                .withRequestBody(equalToJson("{\"side\":\"SELL\",\"amount\":7}", true, true)));
    }

    @Test
    @DisplayName("AF-02A: insufficient funds (422) rejects the order without writing it and keeps the breaker closed")
    void insufficientFunds() {
        ledgerServer.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(422)));

        for (int i = 0; i < 25; i++) {
            assertThatThrownBy(() -> service.place(buy(52_000, 10))).isInstanceOf(InsufficientFundsException.class);
        }

        assertThat(journaled).isEmpty();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    @DisplayName("EF-02A, SRS-NFR-REL-06: Ledger timeout of 2 s gives 503 and a compensating release")
    void ledgerTimeoutCompensates() {
        ledgerServer.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(201)
                .withFixedDelay(2_500)));
        ledgerServer.stubFor(delete(urlPathMatching("/internal/v1/reservations/.*")).willReturn(aResponse()
                .withStatus(404)));

        long started = System.nanoTime();
        assertThatThrownBy(() -> service.place(buy(52_000, 10)))
                .isInstanceOf(DependencyUnavailableException.class)
                .satisfies(e -> assertThat(((DependencyUnavailableException) e).outcomeUnknown()).isTrue());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000;

        assertThat(elapsedMs).isLessThan(2_400);
        assertThat(journaled).isEmpty();
        awaitRelease(UuidV5.from(OWNER, KEY));
    }

    @Test
    @DisplayName("SRS-NFR-REL-06: breaker opens after >= 50 % failures in 20 calls and then fails fast without calls")
    void circuitBreakerOpens() {
        ledgerServer.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(503)));
        ledgerServer.stubFor(delete(urlPathMatching("/internal/v1/reservations/.*")).willReturn(aResponse()
                .withStatus(200)));

        while (circuitBreaker.getState() == CircuitBreaker.State.CLOSED) {
            assertThatThrownBy(() -> service.place(buy(52_000, 10))).isInstanceOf(DependencyUnavailableException.class);
        }
        CircuitBreaker.Metrics metrics = circuitBreaker.getMetrics();
        assertThat(circuitBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(metrics.getNumberOfBufferedCalls()).isEqualTo(20);
        assertThat(metrics.getFailureRate()).isGreaterThanOrEqualTo(50f);
        int postsWhenOpened = ledgerServer.findAll(postRequestedFor(urlEqualTo("/internal/v1/reservations"))).size();

        assertThatThrownBy(() -> service.place(buy(52_000, 10)))
                .isInstanceOf(DependencyUnavailableException.class)
                .satisfies(e -> assertThat(((DependencyUnavailableException) e).outcomeUnknown()).isFalse());
        ledgerServer.verify(postsWhenOpened, postRequestedFor(urlEqualTo("/internal/v1/reservations")));
    }

    @Test
    @DisplayName("EF-02B: journal write not acknowledged releases the reservation and returns 503")
    void journalFailureReleasesReservation() {
        ledgerServer.stubFor(post("/internal/v1/reservations").willReturn(aResponse().withStatus(201)));
        ledgerServer.stubFor(delete(urlPathMatching("/internal/v1/reservations/.*")).willReturn(aResponse()
                .withStatus(200)));
        journalBehaviour = command -> {
            throw new DependencyUnavailableException("not acknowledged", false, null);
        };

        assertThatThrownBy(() -> service.place(buy(52_000, 10))).isInstanceOf(DependencyUnavailableException.class);

        awaitRelease(UuidV5.from(OWNER, KEY));
    }

    @Test
    @DisplayName("SRS-NFR-SEC-05: LIMIT and MARKET BUY need a price (IM-12)")
    void priceRules() {
        assertThatThrownBy(() -> service.place(new PlaceOrderInput(OWNER, INSTRUMENT, KEY, Side.SELL, OrderType.LIMIT,
                null, 1))).isInstanceOf(InvalidOrderException.class);
        assertThatThrownBy(() -> service.place(new PlaceOrderInput(OWNER, INSTRUMENT, KEY, Side.BUY, OrderType.MARKET,
                null, 1))).isInstanceOf(InvalidOrderException.class)
                .satisfies(e -> assertThat(((InvalidOrderException) e).field()).isEqualTo("priceMinor"));
        ledgerServer.verify(0, postRequestedFor(urlEqualTo("/internal/v1/reservations")));
    }

    @Test
    @DisplayName("SRS-FUN-16: cancel returns the cancelled order; 404 for foreign or unknown, 409 for inactive")
    void cancelOutcomes() {
        UUID orderId = new UUID(9, 1);
        RestingOrder resting = new RestingOrder(orderId, OWNER, Side.BUY, 52_000, 10, 6, 3);
        KnownOrder known = new KnownOrder(orderId, OWNER, NOW);

        respondToCancel(new MatchResult(orderId, OrderStatus.CANCELLED, 4, 0,
                List.of(new OrderCancelled(INSTRUMENT, orderId, OWNER, 6, OrderCancelled.Reason.OWNER_REQUEST))),
                Optional.of(resting), Optional.of(known));
        assertThat(service.cancel(OWNER, INSTRUMENT, orderId)).isEqualTo(new OrderView(orderId, INSTRUMENT,
                Side.BUY, OrderType.LIMIT, 52_000L, 10, 0, OrderStatus.CANCELLED, NOW));

        respondToCancel(rejected(orderId, OrderRejected.Reason.ORDER_NOT_FOUND), Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> service.cancel(OWNER, INSTRUMENT, orderId)).isInstanceOf(OrderNotFoundException.class);

        respondToCancel(rejected(orderId, OrderRejected.Reason.ORDER_NOT_ACTIVE), Optional.empty(), Optional.of(known));
        assertThatThrownBy(() -> service.cancel(OWNER, INSTRUMENT, orderId))
                .isInstanceOf(OrderNotActiveException.class);
    }

    @Test
    @DisplayName("SRS-FUN-16: cancel not applied in time gives 503")
    void cancelTimeout() {
        assertThatThrownBy(() -> service.cancel(OWNER, INSTRUMENT, new UUID(9, 2)))
                .isInstanceOf(DependencyUnavailableException.class);
        assertThat(journaled).singleElement().isInstanceOf(CancelOrder.class);
    }

    @Test
    void releaseTreatsMissingReservationAsReleased() {
        ledgerServer.stubFor(delete(urlPathMatching("/internal/v1/reservations/.*")).willReturn(aResponse()
                .withStatus(404)));

        ledger.release(new UUID(9, 3));

        ledgerServer.verify(deleteRequestedFor(urlEqualTo("/internal/v1/reservations/" + new UUID(9, 3))));
    }

    private void respondToCancel(MatchResult result, Optional<RestingOrder> before, Optional<KnownOrder> known) {
        journalBehaviour = command -> cancels.onProcessed(new CommandOutcome(INSTRUMENT, command, result, before,
                known));
    }

    private static MatchResult rejected(UUID orderId, OrderRejected.Reason reason) {
        return new MatchResult(orderId, OrderStatus.REJECTED, 0, 0,
                List.of(new OrderRejected(INSTRUMENT, orderId, OWNER, reason)));
    }

    private void awaitRelease(UUID orderId) {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (ledgerServer.findAll(deleteRequestedFor(urlEqualTo("/internal/v1/reservations/" + orderId))).isEmpty()) {
            assertThat(System.nanoTime()).as("compensating release").isLessThan(deadline);
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
