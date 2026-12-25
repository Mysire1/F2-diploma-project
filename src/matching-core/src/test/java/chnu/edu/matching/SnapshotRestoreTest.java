package chnu.edu.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.OrderRejected;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SnapshotRestoreTest {

    private static final UUID INSTRUMENT = UUID.fromString("0190a6f2-1111-7000-8000-000000000001");
    private static final UUID ALICE = new UUID(7, 1);
    private static final UUID BOB = new UUID(7, 2);
    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");

    private static PlaceOrder limit(long id, UUID owner, Side side, long price, long qty, Instant at) {
        return PlaceOrder.limit(new UUID(9, id), owner, side, price, qty, at);
    }

    private static MatchingEngine populated() {
        MatchingEngine engine = new MatchingEngine();
        engine.handle(INSTRUMENT, limit(1, ALICE, Side.SELL, 50_000, 5, T0));
        engine.handle(INSTRUMENT, limit(2, BOB, Side.SELL, 50_000, 3, T0));
        engine.handle(INSTRUMENT, limit(3, BOB, Side.BUY, 49_000, 4, T0));
        engine.handle(INSTRUMENT, limit(4, BOB, Side.BUY, 50_000, 2, T0));
        return engine;
    }

    @Test
    @DisplayName("SRS-NFR-REL-04: restored book equals the original and continues identically")
    void restoredBookBehavesLikeOriginal() {
        MatchingEngine original = populated();
        BookSnapshot snapshot = original.snapshot(INSTRUMENT).orElseThrow();

        MatchingEngine restored = new MatchingEngine();
        restored.restore(snapshot);

        assertThat(restored.snapshot(INSTRUMENT)).contains(snapshot);
        PlaceOrder next = limit(5, BOB, Side.BUY, 50_000, 6, T0);
        assertThat(restored.handle(INSTRUMENT, next)).isEqualTo(original.handle(INSTRUMENT, next));
        assertThat(restored.snapshot(INSTRUMENT)).isEqualTo(original.snapshot(INSTRUMENT));
    }

    @Test
    @DisplayName("SRS-NFR-REL-04: snapshot keeps FIFO order, last sequence and known order ids")
    void snapshotContent() {
        BookSnapshot snapshot = populated().snapshot(INSTRUMENT).orElseThrow();

        assertThat(snapshot.lastSequence()).isEqualTo(5);
        assertThat(snapshot.orders()).extracting(RestingOrder::orderId)
                .containsExactly(new UUID(9, 3), new UUID(9, 1), new UUID(9, 2));
        assertThat(snapshot.orders().get(1).remainingQuantity()).isEqualTo(3);
        assertThat(snapshot.knownOrders()).extracting(KnownOrder::orderId)
                .containsExactly(new UUID(9, 1), new UUID(9, 2), new UUID(9, 3), new UUID(9, 4));
    }

    @Test
    @DisplayName("SRS-FUN-15: duplicate orderId is rejected after restore; foreign cancel stays not found")
    void deduplicationSurvivesRestore() {
        MatchingEngine restored = new MatchingEngine();
        restored.restore(populated().snapshot(INSTRUMENT).orElseThrow());

        MatchResult duplicate = restored.handle(INSTRUMENT, limit(4, BOB, Side.BUY, 50_000, 2, T0));
        MatchResult foreignCancel = restored.handle(INSTRUMENT, new CancelOrder(new UUID(9, 1), BOB));
        MatchResult inactiveCancel = restored.handle(INSTRUMENT, new CancelOrder(new UUID(9, 4), BOB));

        assertThat(((OrderRejected) duplicate.events().getFirst()).reason())
                .isEqualTo(OrderRejected.Reason.DUPLICATE_ORDER_ID);
        assertThat(((OrderRejected) foreignCancel.events().getFirst()).reason())
                .isEqualTo(OrderRejected.Reason.ORDER_NOT_FOUND);
        assertThat(((OrderRejected) inactiveCancel.events().getFirst()).reason())
                .isEqualTo(OrderRejected.Reason.ORDER_NOT_ACTIVE);
    }

    @Test
    @DisplayName("SRS-FUN-16: cancelling a partially filled order after restore reports the same filled quantity")
    void cancelAfterRestoreKeepsFilledQuantity() {
        MatchingEngine original = populated();
        MatchingEngine restored = new MatchingEngine();
        restored.restore(original.snapshot(INSTRUMENT).orElseThrow());
        CancelOrder cancel = new CancelOrder(new UUID(9, 1), ALICE);

        MatchResult result = restored.handle(INSTRUMENT, cancel);

        assertThat(result).isEqualTo(original.handle(INSTRUMENT, cancel));
        assertThat(result.filledQuantity()).isEqualTo(2);
    }

    @Test
    @DisplayName("SRS-NFR-REL-07: inactive order ids older than the 24 h window are forgotten, active ones kept")
    void deduplicationWindow() {
        MatchingEngine engine = new MatchingEngine();
        engine.handle(INSTRUMENT, limit(1, ALICE, Side.SELL, 50_000, 1, T0));
        engine.handle(INSTRUMENT, limit(2, BOB, Side.BUY, 50_000, 1, T0));
        engine.handle(INSTRUMENT, limit(3, ALICE, Side.SELL, 51_000, 1, T0));
        Instant later = T0.plus(Duration.ofHours(25));
        engine.handle(INSTRUMENT, limit(4, ALICE, Side.SELL, 52_000, 1, later));

        int forgotten = engine.forgetInactiveOrdersSubmittedBefore(INSTRUMENT, later.minus(Duration.ofHours(24)));

        assertThat(forgotten).isEqualTo(2);
        assertThat(engine.forgetInactiveOrdersSubmittedBefore(new UUID(1, 1), later)).isZero();
        assertThat(engine.snapshot(INSTRUMENT).orElseThrow().knownOrders()).extracting(KnownOrder::orderId)
                .containsExactly(new UUID(9, 3), new UUID(9, 4));
    }

    @Test
    void inconsistentSnapshotIsRejected() {
        RestingOrder orphan = new RestingOrder(new UUID(9, 1), ALICE, Side.SELL, 50_000, 1, 1, 1);
        BookSnapshot unknownOrder = new BookSnapshot(INSTRUMENT, 1, List.of(orphan), List.of());
        BookSnapshot futureSequence = new BookSnapshot(INSTRUMENT, 0, List.of(orphan),
                List.of(new KnownOrder(orphan.orderId(), ALICE, T0)));
        MatchingEngine engine = new MatchingEngine();

        assertThatThrownBy(() -> engine.restore(unknownOrder)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> engine.restore(futureSequence)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void engineManagesBooks() {
        MatchingEngine engine = populated();

        assertThat(engine.instruments()).containsExactly(INSTRUMENT);
        engine.remove(INSTRUMENT);
        assertThat(engine.instruments()).isEmpty();
        assertThat(engine.snapshot(INSTRUMENT)).isEmpty();
        assertThat(engine.handle(INSTRUMENT, PlaceOrder.limit(new UUID(9, 9), ALICE, Side.BUY, 1, 1, null)).status())
                .isEqualTo(OrderStatus.REJECTED);
    }
}
