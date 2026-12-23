package chnu.edu.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.groups.Tuple.tuple;

import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.event.OrderAccepted;
import chnu.edu.matching.event.OrderCancelled;
import chnu.edu.matching.event.OrderRejected;
import chnu.edu.matching.event.TradeExecuted;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MatchingEngineTest {

    private static final UUID INSTRUMENT = UUID.fromString("0190a6f2-1111-7000-8000-000000000001");
    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    private static final UUID ALICE = UUID.fromString("0190a6f2-aaaa-7000-8000-000000000001");
    private static final UUID BOB = UUID.fromString("0190a6f2-bbbb-7000-8000-000000000002");
    private static final UUID CAROL = UUID.fromString("0190a6f2-cccc-7000-8000-000000000003");

    private MatchingEngine engine;
    private long nextId;

    @BeforeEach
    void setUp() {
        engine = new MatchingEngine();
        nextId = 1;
    }

    private UUID newId() {
        return new UUID(0x0190a6f2_0000_7000L, 0x8000_0000_0000_0000L | nextId++);
    }

    private MatchResult limit(UUID owner, Side side, long price, long qty) {
        return engine.handle(INSTRUMENT, PlaceOrder.limit(newId(), owner, side, price, qty, T0));
    }

    private MatchResult market(UUID owner, Side side, long qty) {
        return engine.handle(INSTRUMENT, PlaceOrder.market(newId(), owner, side, qty, T0));
    }

    private OrderBook book() {
        return engine.book(INSTRUMENT).orElseThrow();
    }

    private static List<TradeExecuted> trades(MatchResult result) {
        return result.events().stream()
                .filter(TradeExecuted.class::isInstance)
                .map(TradeExecuted.class::cast)
                .toList();
    }

    private static <T extends EngineEvent> T last(MatchResult result, Class<T> type) {
        EngineEvent event = result.events().getLast();
        assertThat(event).isInstanceOf(type);
        return type.cast(event);
    }

    @Nested
    @DisplayName("SRS-FUN-15: Price-Time Priority")
    class PriceTimePriority {

        @Test
        @DisplayName("SRS-FUN-15: limit order on an empty book rests with status NEW")
        void limitOrderOnEmptyBookRests() {
            MatchResult result = limit(ALICE, Side.BUY, 50_000, 10);

            assertThat(result.status()).isEqualTo(OrderStatus.NEW);
            assertThat(result.remainingQuantity()).isEqualTo(10);
            assertThat(result.events()).singleElement().isInstanceOf(OrderAccepted.class);
            assertThat(book().bestBid()).hasValue(50_000);
            assertThat(book().bestAsk()).isEmpty();
        }

        @Test
        @DisplayName("SRS-FUN-15: best price is executed first")
        void pricePriority() {
            limit(ALICE, Side.SELL, 52_500, 5);
            limit(BOB, Side.SELL, 51_000, 5);

            MatchResult result = limit(CAROL, Side.BUY, 53_000, 5);

            assertThat(trades(result)).singleElement()
                    .satisfies(t -> assertThat(t.priceMinor()).isEqualTo(51_000))
                    .satisfies(t -> assertThat(t.sellerId()).isEqualTo(BOB));
            assertThat(book().bestAsk()).hasValue(52_500);
        }

        @Test
        @DisplayName("SRS-FUN-15: at equal price the earlier order is executed first (FIFO)")
        void timePriority() {
            UUID first = limit(ALICE, Side.SELL, 50_000, 5).orderId();
            limit(BOB, Side.SELL, 50_000, 5);

            MatchResult result = limit(CAROL, Side.BUY, 50_000, 5);

            assertThat(trades(result)).singleElement()
                    .satisfies(t -> assertThat(t.sellOrderId()).isEqualTo(first));
            assertThat(book().ordersAt(Side.SELL, 50_000)).extracting(RestingOrder::ownerId).containsExactly(BOB);
        }

        @Test
        @DisplayName("SRS-FUN-15: trade price equals the price of the resting order")
        void tradePriceIsRestingPrice() {
            limit(ALICE, Side.SELL, 50_000, 10);

            MatchResult result = limit(BOB, Side.BUY, 52_000, 10);

            assertThat(result.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(trades(result)).singleElement()
                    .satisfies(t -> assertThat(t.priceMinor()).isEqualTo(50_000))
                    .satisfies(t -> assertThat(t.buyerId()).isEqualTo(BOB))
                    .satisfies(t -> assertThat(t.sellerId()).isEqualTo(ALICE));
        }

        @Test
        @DisplayName("SRS-FUN-15: order sweeps several price levels and removes emptied levels")
        void sweepsMultipleLevels() {
            limit(ALICE, Side.SELL, 50_000, 3);
            limit(BOB, Side.SELL, 50_100, 3);
            limit(ALICE, Side.SELL, 50_200, 3);

            MatchResult result = limit(CAROL, Side.BUY, 50_100, 5);

            assertThat(trades(result)).extracting(TradeExecuted::priceMinor, TradeExecuted::quantity)
                    .containsExactly(tuple(50_000L, 3L),
                            tuple(50_100L, 2L));
            assertThat(result.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(book().volumeAt(Side.SELL, 50_000)).isZero();
            assertThat(book().volumeAt(Side.SELL, 50_100)).isEqualTo(1);
            assertThat(book().bestAsk()).hasValue(50_100);
        }

        @Test
        @DisplayName("SRS-FUN-15: limit order stops at a non-crossing level and rests the remainder")
        void partialFillRestsRemainder() {
            limit(ALICE, Side.SELL, 50_000, 4);
            limit(BOB, Side.SELL, 53_000, 10);

            MatchResult result = limit(CAROL, Side.BUY, 52_000, 10);

            assertThat(result.status()).isEqualTo(OrderStatus.PARTIALLY_FILLED);
            assertThat(result.filledQuantity()).isEqualTo(4);
            assertThat(result.remainingQuantity()).isEqualTo(6);
            assertThat(book().bestBid()).hasValue(52_000);
            assertThat(book().volumeAt(Side.BUY, 52_000)).isEqualTo(6);
            assertThat(book().bestAsk()).hasValue(53_000);
        }

        @Test
        @DisplayName("SRS-FUN-15: sell order matches against the highest bid")
        void sellMatchesHighestBid() {
            limit(ALICE, Side.BUY, 49_000, 5);
            limit(BOB, Side.BUY, 49_500, 5);

            MatchResult result = limit(CAROL, Side.SELL, 49_000, 7);

            assertThat(trades(result)).extracting(TradeExecuted::priceMinor).containsExactly(49_500L, 49_000L);
            assertThat(result.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(book().volumeAt(Side.BUY, 49_000)).isEqualTo(3);
        }
    }

    @Nested
    @DisplayName("SRS-FUN-15: market orders")
    class MarketOrders {

        @Test
        @DisplayName("SRS-FUN-15: market order on an empty book is cancelled with full release")
        void marketOrderWithoutLiquidity() {
            MatchResult result = market(ALICE, Side.BUY, 10);

            assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(trades(result)).isEmpty();
            assertThat(last(result, OrderCancelled.class))
                    .satisfies(c -> assertThat(c.cancelledQuantity()).isEqualTo(10))
                    .satisfies(c -> assertThat(c.reason()).isEqualTo(OrderCancelled.Reason.NO_LIQUIDITY));
            assertThat(book().restingOrders()).isEmpty();
        }

        @Test
        @DisplayName("SRS-FUN-15: market order takes available liquidity at any price and cancels the rest")
        void marketOrderPartialLiquidity() {
            limit(ALICE, Side.SELL, 50_000, 3);
            limit(BOB, Side.SELL, 90_000, 2);

            MatchResult result = market(CAROL, Side.BUY, 10);

            assertThat(trades(result)).extracting(TradeExecuted::priceMinor).containsExactly(50_000L, 90_000L);
            assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(result.filledQuantity()).isEqualTo(5);
            assertThat(result.remainingQuantity()).isZero();
            assertThat(last(result, OrderCancelled.class).cancelledQuantity()).isEqualTo(5);
            assertThat(book().restingOrders()).isEmpty();
        }

        @Test
        @DisplayName("SRS-FUN-15: market order with a protection price does not trade worse than the limit (IM-12)")
        void marketOrderWithProtectionPrice() {
            limit(ALICE, Side.SELL, 50_000, 3);
            limit(BOB, Side.SELL, 90_000, 5);

            MatchResult result = engine.handle(INSTRUMENT,
                    PlaceOrder.market(newId(), CAROL, Side.BUY, 60_000, 10, T0));

            assertThat(trades(result)).extracting(TradeExecuted::priceMinor).containsExactly(50_000L);
            assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(last(result, OrderCancelled.class))
                    .satisfies(c -> assertThat(c.cancelledQuantity()).isEqualTo(7))
                    .satisfies(c -> assertThat(c.reason()).isEqualTo(OrderCancelled.Reason.NO_LIQUIDITY));
            assertThat(book().bestBid()).isEmpty();
            assertThat(book().volumeAt(Side.SELL, 90_000)).isEqualTo(5);
        }

        @Test
        @DisplayName("SRS-FUN-15: fully filled market order is FILLED and never rests")
        void marketOrderFilled() {
            limit(ALICE, Side.BUY, 50_000, 10);

            MatchResult result = market(BOB, Side.SELL, 4);

            assertThat(result.status()).isEqualTo(OrderStatus.FILLED);
            assertThat(book().volumeAt(Side.BUY, 50_000)).isEqualTo(6);
            assertThat(book().contains(result.orderId())).isFalse();
        }
    }

    @Nested
    @DisplayName("Self-Trade Prevention (IM-10)")
    class SelfTradePrevention {

        @Test
        @DisplayName("SRS-FUN-15: incoming order meeting own resting order is cancelled, book stays uncrossed")
        void selfTradeCancelsIncomingRemainder() {
            UUID ownAsk = limit(ALICE, Side.SELL, 50_000, 5).orderId();

            MatchResult result = limit(ALICE, Side.BUY, 52_000, 5);

            assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(trades(result)).isEmpty();
            assertThat(last(result, OrderCancelled.class).reason())
                    .isEqualTo(OrderCancelled.Reason.SELF_TRADE_PREVENTION);
            assertThat(book().contains(ownAsk)).isTrue();
            assertThat(book().bestBid()).isEmpty();
        }

        @Test
        @DisplayName("SRS-FUN-15: trades with other owners before the own order are kept")
        void tradesBeforeOwnOrderAreKept() {
            limit(BOB, Side.SELL, 50_000, 3);
            limit(ALICE, Side.SELL, 50_000, 5);
            limit(CAROL, Side.SELL, 50_000, 5);

            MatchResult result = limit(ALICE, Side.BUY, 50_000, 10);

            assertThat(trades(result)).singleElement()
                    .satisfies(t -> assertThat(t.sellerId()).isEqualTo(BOB))
                    .satisfies(t -> assertThat(t.quantity()).isEqualTo(3));
            assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(result.filledQuantity()).isEqualTo(3);
            assertThat(last(result, OrderCancelled.class).cancelledQuantity()).isEqualTo(7);
            assertThat(book().ordersAt(Side.SELL, 50_000)).extracting(RestingOrder::ownerId)
                    .containsExactly(ALICE, CAROL);
        }
    }

    @Nested
    @DisplayName("SRS-FUN-16: cancellation")
    class Cancellation {

        @Test
        @DisplayName("SRS-FUN-16: owner cancels an active order and the level is removed")
        void ownerCancelsOrder() {
            UUID orderId = limit(ALICE, Side.BUY, 50_000, 10).orderId();
            limit(BOB, Side.SELL, 50_000, 4);

            MatchResult result = engine.handle(INSTRUMENT, new CancelOrder(orderId, ALICE));

            assertThat(result.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(result.filledQuantity()).isEqualTo(4);
            assertThat(result.remainingQuantity()).isZero();
            assertThat(last(result, OrderCancelled.class))
                    .satisfies(c -> assertThat(c.cancelledQuantity()).isEqualTo(6))
                    .satisfies(c -> assertThat(c.reason()).isEqualTo(OrderCancelled.Reason.OWNER_REQUEST));
            assertThat(book().bestBid()).isEmpty();
        }

        @Test
        @DisplayName("SRS-FUN-16: cancelling keeps other orders of the level in FIFO order")
        void cancelInMiddleOfLevel() {
            UUID first = limit(ALICE, Side.SELL, 50_000, 1).orderId();
            UUID middle = limit(BOB, Side.SELL, 50_000, 1).orderId();
            UUID lastOrder = limit(CAROL, Side.SELL, 50_000, 1).orderId();

            engine.handle(INSTRUMENT, new CancelOrder(middle, BOB));

            assertThat(book().ordersAt(Side.SELL, 50_000)).extracting(RestingOrder::orderId)
                    .containsExactly(first, lastOrder);
        }

        @Test
        @DisplayName("SRS-FUN-16: another owner's order is reported as not found")
        void foreignOrderNotFound() {
            UUID orderId = limit(ALICE, Side.BUY, 50_000, 10).orderId();

            MatchResult result = engine.handle(INSTRUMENT, new CancelOrder(orderId, BOB));

            assertThat(last(result, OrderRejected.class).reason()).isEqualTo(OrderRejected.Reason.ORDER_NOT_FOUND);
            assertThat(book().contains(orderId)).isTrue();
        }

        @Test
        @DisplayName("SRS-FUN-16: filled or already cancelled order is not active")
        void inactiveOrder() {
            UUID orderId = limit(ALICE, Side.BUY, 50_000, 2).orderId();
            limit(BOB, Side.SELL, 50_000, 2);

            MatchResult result = engine.handle(INSTRUMENT, new CancelOrder(orderId, ALICE));

            assertThat(result.status()).isEqualTo(OrderStatus.REJECTED);
            assertThat(last(result, OrderRejected.class).reason()).isEqualTo(OrderRejected.Reason.ORDER_NOT_ACTIVE);
        }

        @Test
        @DisplayName("SRS-FUN-16: unknown order or unknown instrument is not found")
        void unknownOrder() {
            limit(ALICE, Side.BUY, 50_000, 1);
            UUID otherInstrument = UUID.fromString("0190a6f2-2222-7000-8000-000000000002");

            MatchResult unknownOrder = engine.handle(INSTRUMENT, new CancelOrder(newId(), ALICE));
            MatchResult unknownBook = engine.handle(otherInstrument, new CancelOrder(newId(), ALICE));

            assertThat(last(unknownOrder, OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.ORDER_NOT_FOUND);
            assertThat(last(unknownBook, OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.ORDER_NOT_FOUND);
            assertThat(engine.book(otherInstrument)).isEmpty();
        }

        @Test
        @DisplayName("SRS-FUN-16: cancel command without ids is invalid")
        void cancelWithoutIds() {
            limit(ALICE, Side.BUY, 50_000, 1);

            MatchResult result = engine.handle(INSTRUMENT, new CancelOrder(null, ALICE));

            assertThat(last(result, OrderRejected.class).reason()).isEqualTo(OrderRejected.Reason.INVALID_ORDER);
        }
    }

    @Nested
    @DisplayName("Validation (2.6.4, step 1)")
    class Validation {

        @Test
        @DisplayName("SRS-FUN-15: non-positive quantity, non-positive limit price and missing fields are rejected")
        void invalidOrdersRejected() {
            assertThat(last(limit(ALICE, Side.BUY, 50_000, 0), OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.INVALID_QUANTITY);
            assertThat(last(limit(ALICE, Side.BUY, 0, 5), OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.INVALID_PRICE);
            assertThat(last(limit(ALICE, null, 50_000, 5), OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.INVALID_ORDER);
            assertThat(last(limit(null, Side.BUY, 50_000, 5), OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.INVALID_ORDER);
            assertThat(book().restingOrders()).isEmpty();
            assertThat(book().lastSequence()).isZero();
        }

        @Test
        @DisplayName("SRS-FUN-15: market order without price is valid")
        void marketOrderNeedsNoPrice() {
            assertThat(market(ALICE, Side.SELL, 1).status()).isEqualTo(OrderStatus.CANCELLED);
        }

        @Test
        @DisplayName("SRS-FUN-15: duplicate orderId is rejected without changing the book")
        void duplicateOrderIdRejected() {
            UUID orderId = newId();
            engine.handle(INSTRUMENT, PlaceOrder.limit(orderId, ALICE, Side.BUY, 50_000, 1, T0));

            MatchResult result = engine.handle(INSTRUMENT, PlaceOrder.limit(orderId, ALICE, Side.BUY, 50_000, 1, T0));

            assertThat(last(result, OrderRejected.class).reason())
                    .isEqualTo(OrderRejected.Reason.DUPLICATE_ORDER_ID);
            assertThat(book().volumeAt(Side.BUY, 50_000)).isEqualTo(1);
        }

        @Test
        void nullArgumentsAreProgrammingErrors() {
            PlaceOrder command = PlaceOrder.market(newId(), ALICE, Side.BUY, 1, T0);

            assertThatThrownBy(() -> engine.handle(null, command)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> engine.handle(INSTRUMENT, null)).isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    @DisplayName("Determinism (SRS-NFR-REL-04)")
    class Determinism {

        @Test
        @DisplayName("SRS-NFR-REL-04: same command sequence produces same results, events and trade ids")
        void replayProducesSameEvents() {
            List<EngineCommand> commands = List.of(
                    PlaceOrder.limit(new UUID(1, 1), ALICE, Side.SELL, 50_000, 5, T0),
                    PlaceOrder.limit(new UUID(1, 2), BOB, Side.SELL, 50_100, 5, T0),
                    PlaceOrder.limit(new UUID(1, 3), CAROL, Side.BUY, 50_100, 7, T0),
                    new CancelOrder(new UUID(1, 2), BOB),
                    PlaceOrder.market(new UUID(1, 4), ALICE, Side.BUY, 3, T0));

            assertThat(run(commands)).isEqualTo(run(commands));
        }

        @Test
        @DisplayName("SRS-NFR-REL-04: sequence numbers grow monotonically for orders and trades")
        void sequencesAreMonotonic() {
            MatchResult first = limit(ALICE, Side.SELL, 50_000, 5);
            MatchResult second = limit(BOB, Side.BUY, 50_000, 5);

            assertThat(((OrderAccepted) first.events().getFirst()).sequence()).isEqualTo(1);
            assertThat(((OrderAccepted) second.events().getFirst()).sequence()).isEqualTo(2);
            assertThat(trades(second).getFirst().sequence()).isEqualTo(3);
            assertThat(book().lastSequence()).isEqualTo(3);
        }

        private List<MatchResult> run(List<EngineCommand> commands) {
            MatchingEngine replay = new MatchingEngine();
            List<MatchResult> results = new ArrayList<>();
            commands.forEach(command -> results.add(replay.handle(INSTRUMENT, command)));
            return results;
        }
    }

    @Test
    @DisplayName("API-WS-01: depth aggregates up to N best levels; order lookups by id and owner")
    void depthAndLookups() {
        UUID first = limit(ALICE, Side.BUY, 49_000, 2).orderId();
        limit(BOB, Side.BUY, 49_000, 3);
        limit(ALICE, Side.BUY, 48_000, 1);
        limit(CAROL, Side.BUY, 47_000, 1);

        assertThat(book().depth(Side.BUY, 2)).containsExactly(new PriceLevel(49_000, 5), new PriceLevel(48_000, 1));
        assertThat(book().depth(Side.SELL, 10)).isEmpty();
        assertThat(book().restingOrder(first)).hasValueSatisfying(o -> assertThat(o.quantity()).isEqualTo(2));
        assertThat(book().restingOrder(newId())).isEmpty();
        assertThat(book().knownOrder(first)).hasValueSatisfying(k -> assertThat(k.submittedAt()).isEqualTo(T0));
        assertThat(book().ordersOf(ALICE)).extracting(RestingOrder::priceMinor).containsExactly(49_000L, 48_000L);
    }

    @Test
    void restingOrdersListsBidsThenAsksInPriority() {
        limit(ALICE, Side.BUY, 49_000, 1);
        limit(BOB, Side.BUY, 49_500, 1);
        limit(CAROL, Side.SELL, 51_000, 1);
        limit(ALICE, Side.SELL, 50_500, 1);

        assertThat(book().restingOrders()).extracting(RestingOrder::priceMinor)
                .containsExactly(49_500L, 49_000L, 50_500L, 51_000L);
        assertThat(book().ordersAt(Side.BUY, 1)).isEmpty();
        assertThat(book().instrumentId()).isEqualTo(INSTRUMENT);
    }

    @Test
    @DisplayName("Order.fill rejects quantities outside [1..remaining]")
    void fillRejectsInvalidQuantity() {
        Order order = new Order(PlaceOrder.limit(newId(), ALICE, Side.BUY, 50_000, 5, T0), 1);

        assertThatThrownBy(() -> order.fill(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> order.fill(6)).isInstanceOf(IllegalArgumentException.class);
        order.fill(5);
        assertThat(order.isFilled()).isTrue();
    }
}
