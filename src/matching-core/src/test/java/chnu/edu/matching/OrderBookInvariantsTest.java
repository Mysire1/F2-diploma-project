package chnu.edu.matching;

import static org.assertj.core.api.Assertions.assertThat;

import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.event.OrderAccepted;
import chnu.edu.matching.event.OrderCancelled;
import chnu.edu.matching.event.TradeExecuted;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Label;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;

/** Property-based перевірка інваріантів книги заявок на довільних послідовностях команд. */
class OrderBookInvariantsTest {

    private static final UUID INSTRUMENT = UUID.fromString("0190a6f2-1111-7000-8000-000000000001");
    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");
    private static final List<UUID> OWNERS = List.of(new UUID(7, 1), new UUID(7, 2), new UUID(7, 3));

    /** Дія генератора: подання заявки або скасування раніше поданої (за індексом). */
    record Action(boolean cancel, int ownerIndex, Side side, OrderType type, long priceMinor, long quantity,
                  int cancelIndex) {
    }

    @Provide
    Arbitrary<List<Action>> actions() {
        Arbitrary<Action> action = Combinators.combine(
                Arbitraries.integers().between(0, 9).map(n -> n == 0),
                Arbitraries.integers().between(0, OWNERS.size() - 1),
                Arbitraries.of(Side.class),
                Arbitraries.of(OrderType.LIMIT, OrderType.LIMIT, OrderType.LIMIT, OrderType.MARKET),
                Arbitraries.longs().between(97, 103).map(p -> p * 100),
                Arbitraries.longs().between(1, 20),
                Arbitraries.integers().between(0, 1_000))
                .as(Action::new);
        return action.list().ofMinSize(1).ofMaxSize(200);
    }

    @Property(tries = 300)
    @Label("SRS-FUN-15: book is never crossed and price levels keep FIFO order")
    void bookIsUncrossedAndFifo(@ForAll("actions") List<Action> actions) {
        MatchingEngine engine = new MatchingEngine();
        List<UUID> placed = new ArrayList<>();

        for (Action action : actions) {
            engine.handle(INSTRUMENT, toCommand(action, placed));
            OrderBook book = engine.book(INSTRUMENT).orElseThrow();

            if (book.bestBid().isPresent() && book.bestAsk().isPresent()) {
                assertThat(book.bestBid().getAsLong()).isLessThan(book.bestAsk().getAsLong());
            }
            for (RestingOrder order : book.restingOrders()) {
                assertThat(order.remainingQuantity()).isPositive();
                List<Long> sequences = book.ordersAt(order.side(), order.priceMinor()).stream()
                        .map(RestingOrder::sequence).toList();
                assertThat(sequences).isSorted().doesNotHaveDuplicates();
            }
        }
    }

    @Property(tries = 300)
    @Label("SRS-FUN-15: quantity is conserved: accepted = traded + cancelled + resting")
    void quantityIsConserved(@ForAll("actions") List<Action> actions) {
        MatchingEngine engine = new MatchingEngine();
        List<UUID> placed = new ArrayList<>();
        Map<UUID, Long> accepted = new HashMap<>();
        Map<UUID, Long> accounted = new HashMap<>();

        for (Action action : actions) {
            MatchResult result = engine.handle(INSTRUMENT, toCommand(action, placed));
            for (EngineEvent event : result.events()) {
                switch (event) {
                    case OrderAccepted a -> accepted.put(a.orderId(), a.quantity());
                    case TradeExecuted t -> {
                        accounted.merge(t.buyOrderId(), t.quantity(), Long::sum);
                        accounted.merge(t.sellOrderId(), t.quantity(), Long::sum);
                    }
                    case OrderCancelled c -> accounted.merge(c.orderId(), c.cancelledQuantity(), Long::sum);
                    default -> { }
                }
            }
        }
        engine.book(INSTRUMENT).ifPresent(book -> book.restingOrders()
                .forEach(o -> accounted.merge(o.orderId(), o.remainingQuantity(), Long::sum)));

        assertThat(accounted).isEqualTo(accepted.entrySet().stream()
                .filter(e -> e.getValue() > 0)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    @Property(tries = 300)
    @Label("SRS-FUN-15: trades never match an owner with itself and respect the incoming limit price")
    void tradesRespectLimitsAndSelfTradePrevention(@ForAll("actions") List<Action> actions) {
        MatchingEngine engine = new MatchingEngine();
        List<UUID> placed = new ArrayList<>();

        for (Action action : actions) {
            EngineCommand command = toCommand(action, placed);
            MatchResult result = engine.handle(INSTRUMENT, command);
            for (EngineEvent event : result.events()) {
                if (event instanceof TradeExecuted trade) {
                    assertThat(trade.buyerId()).isNotEqualTo(trade.sellerId());
                    assertThat(trade.quantity()).isPositive();
                    if (command instanceof PlaceOrder place && place.priceMinor() > 0) {
                        if (place.side() == Side.BUY) {
                            assertThat(trade.priceMinor()).isLessThanOrEqualTo(place.priceMinor());
                        } else {
                            assertThat(trade.priceMinor()).isGreaterThanOrEqualTo(place.priceMinor());
                        }
                    }
                }
            }
        }
    }

    @Property(tries = 200)
    @Label("SRS-NFR-REL-04: snapshot at any point + replay of the rest equals uninterrupted processing")
    void snapshotAndReplayIsEquivalent(@ForAll("actions") List<Action> actions,
                                       @ForAll @IntRange(min = 0, max = 200) int cut) {
        List<UUID> placed = new ArrayList<>();
        List<EngineCommand> commands = actions.stream().map(a -> toCommand(a, placed)).toList();
        int split = Math.min(cut, commands.size());

        MatchingEngine uninterrupted = new MatchingEngine();
        MatchingEngine beforeCrash = new MatchingEngine();
        List<MatchResult> expected = new ArrayList<>();
        for (int i = 0; i < commands.size(); i++) {
            MatchResult result = uninterrupted.handle(INSTRUMENT, commands.get(i));
            if (i < split) {
                beforeCrash.handle(INSTRUMENT, commands.get(i));
            } else {
                expected.add(result);
            }
        }

        MatchingEngine recovered = new MatchingEngine();
        beforeCrash.snapshot(INSTRUMENT).ifPresent(recovered::restore);
        List<MatchResult> actual = commands.subList(split, commands.size()).stream()
                .map(command -> recovered.handle(INSTRUMENT, command))
                .toList();

        assertThat(actual).isEqualTo(expected);
        assertThat(recovered.snapshot(INSTRUMENT)).isEqualTo(uninterrupted.snapshot(INSTRUMENT));
    }

    private static EngineCommand toCommand(Action action, List<UUID> placed) {
        UUID owner = OWNERS.get(action.ownerIndex());
        if (action.cancel() && !placed.isEmpty()) {
            UUID target = placed.get(action.cancelIndex() % placed.size());
            UUID realOwner = OWNERS.get((int) ((target.getLeastSignificantBits() >>> 32) % OWNERS.size()));
            return new CancelOrder(target, action.cancelIndex() % 4 == 0 ? owner : realOwner);
        }
        UUID orderId = new UUID(9, ((long) action.ownerIndex() << 32) | (placed.size() + 1L));
        placed.add(orderId);
        long price = action.type() == OrderType.MARKET && action.cancelIndex() % 2 == 0 ? 0 : action.priceMinor();
        return new PlaceOrder(orderId, owner, action.side(), action.type(), price, action.quantity(), T0);
    }
}
