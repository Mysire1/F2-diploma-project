package chnu.edu.matching.service.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.event.EngineEvent;
import chnu.edu.matching.event.TradeExecuted;
import chnu.edu.matching.service.application.port.EventPublisher;
import chnu.edu.matching.service.application.port.SnapshotStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CommandProcessorTest {

    private static final UUID INSTRUMENT = new UUID(1, 1);
    private static final UUID ALICE = new UUID(7, 1);
    private static final UUID BOB = new UUID(7, 2);
    private static final Instant T0 = Instant.parse("2027-01-10T10:00:00Z");

    private final InMemorySnapshots snapshots = new InMemorySnapshots();
    private final List<EngineEvent> published = new ArrayList<>();
    private final EventPublisher publisher = published::addAll;
    private final Clock clock = Clock.fixed(T0, ZoneOffset.UTC);

    private CommandProcessor processor(MatchingEngine engine, int everyCommands) {
        return new CommandProcessor(engine, snapshots, publisher, clock, everyCommands, Duration.ofHours(1),
                Duration.ofHours(24));
    }

    private static PlaceOrder limit(long id, UUID owner, Side side, long price, long qty) {
        return PlaceOrder.limit(new UUID(9, id), owner, side, price, qty, T0);
    }

    @Test
    @DisplayName("SRS-NFR-REL-04: a snapshot is taken every N commands of a partition")
    void snapshotsEveryNCommands() {
        CommandProcessor processor = processor(new MatchingEngine(), 2);

        processor.process(0, 0, INSTRUMENT, limit(1, ALICE, Side.SELL, 100, 5));
        processor.process(0, 1, INSTRUMENT, limit(2, BOB, Side.BUY, 90, 5));
        assertThat(snapshots.saved).isEmpty();
        processor.process(0, 2, INSTRUMENT, limit(3, BOB, Side.BUY, 100, 1));

        assertThat(snapshots.saved).singleElement().satisfies(s -> {
            assertThat(s.journalOffset()).isEqualTo(1);
            assertThat(s.books()).singleElement().satisfies(b -> assertThat(b.orders()).hasSize(2));
        });
        assertThat(published).filteredOn(TradeExecuted.class::isInstance).hasSize(1);
    }

    @Test
    @DisplayName("SRS-NFR-REL-04: recovery restores books and replays without republishing events")
    void recoveryReplaysSilentlyUntilCommittedPosition() {
        CommandProcessor first = processor(new MatchingEngine(), 2);
        List<PlaceOrder> journal = List.of(
                limit(1, ALICE, Side.SELL, 100, 5),
                limit(2, BOB, Side.BUY, 90, 5),
                limit(3, BOB, Side.BUY, 100, 2),
                limit(4, BOB, Side.BUY, 100, 1));
        for (int i = 0; i < journal.size(); i++) {
            first.process(0, i, INSTRUMENT, journal.get(i));
        }
        published.clear();

        MatchingEngine engine = new MatchingEngine();
        CommandProcessor second = processor(engine, 100);
        long from = second.recover(0, 4);
        assertThat(from).isEqualTo(2);
        assertThat(second.caughtUp()).isFalse();
        assertThat(second.isReady()).isFalse();
        for (int i = (int) from; i < journal.size(); i++) {
            second.process(0, i, INSTRUMENT, journal.get(i));
        }

        assertThat(published).isEmpty();
        assertThat(second.isReady()).isTrue();
        assertThat(processor(new MatchingEngine(), 1).isReady()).isFalse();
        assertThat(second.snapshot(INSTRUMENT)).isEqualTo(first.snapshot(INSTRUMENT));

        second.process(0, 4, INSTRUMENT, limit(5, BOB, Side.BUY, 100, 1));
        assertThat(published).filteredOn(TradeExecuted.class::isInstance).hasSize(1);
    }

    @Test
    void alreadyAppliedOffsetsAreIgnoredAndSkipsAdvanceThePosition() {
        CommandProcessor processor = processor(new MatchingEngine(), 100);

        processor.process(0, 0, INSTRUMENT, limit(1, ALICE, Side.SELL, 100, 5));
        processor.process(0, 0, INSTRUMENT, limit(2, BOB, Side.BUY, 100, 5));
        processor.skip(0, 1);

        assertThat(published).filteredOn(TradeExecuted.class::isInstance).isEmpty();
        assertThat(processor.lastOffset(0)).contains(1L);
        assertThat(processor.lastOffset(5)).isEmpty();
    }

    @Test
    void releasedPartitionDropsItsBooks() {
        MatchingEngine engine = new MatchingEngine();
        CommandProcessor processor = processor(engine, 100);
        processor.process(1, 0, INSTRUMENT, limit(1, ALICE, Side.SELL, 100, 5));
        processor.process(1, 1, INSTRUMENT, new CancelOrder(new UUID(9, 99), ALICE));

        processor.release(1);

        assertThat(engine.instruments()).isEmpty();
    }

    @Test
    void snapshotByTimeAndRejectsInvalidConfiguration() {
        CommandProcessor processor = new CommandProcessor(new MatchingEngine(), snapshots, publisher, clock, 100,
                Duration.ZERO, Duration.ofHours(24));
        processor.process(0, 0, INSTRUMENT, limit(1, ALICE, Side.SELL, 100, 5));
        processor.process(0, 1, INSTRUMENT, limit(2, ALICE, Side.SELL, 101, 5));

        assertThat(snapshots.saved).hasSize(1);
        assertThatThrownBy(() -> new CommandProcessor(new MatchingEngine(), snapshots, publisher, clock, 0,
                Duration.ZERO, Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
    }

    private static final class InMemorySnapshots implements SnapshotStore {
        private final List<PartitionSnapshot> saved = new ArrayList<>();

        @Override
        public void save(PartitionSnapshot snapshot) {
            saved.add(snapshot);
        }

        @Override
        public Optional<PartitionSnapshot> findLatest(int partition, long beforeOffset) {
            return saved.stream()
                    .filter(s -> s.partition() == partition && s.journalOffset() < beforeOffset)
                    .reduce((a, b) -> b);
        }
    }
}
