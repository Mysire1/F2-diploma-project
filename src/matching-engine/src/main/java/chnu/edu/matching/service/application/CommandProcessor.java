package chnu.edu.matching.service.application;

import chnu.edu.matching.BookSnapshot;
import chnu.edu.matching.KnownOrder;
import chnu.edu.matching.MatchResult;
import chnu.edu.matching.MatchingEngine;
import chnu.edu.matching.OrderBook;
import chnu.edu.matching.PriceLevel;
import chnu.edu.matching.RestingOrder;
import chnu.edu.matching.Side;
import chnu.edu.matching.command.CancelOrder;
import chnu.edu.matching.command.EngineCommand;
import chnu.edu.matching.command.PlaceOrder;
import chnu.edu.matching.service.application.port.EventPublisher;
import chnu.edu.matching.service.application.port.ProcessedCommandListener;
import chnu.edu.matching.service.application.port.SnapshotStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.UUID;

/**
 * Прикладний сервіс рушія: застосовує команди журналу до книг заявок, публікує події, робить знімки
 * й відновлює стан розділу після перезапуску (SRS-NFR-REL-04, SRS-NFR-SCAL-02).
 *
 * <p>Стан змінює лише потік споживача журналу (Single Writer); методи синхронізовано, щоб перевірки
 * готовності й запити стану з інших потоків бачили узгоджені дані.
 * Команди з offset меншим за зафіксовану позицію споживача обробляються в режимі відтворення:
 * стан книги оновлюється, але події не публікуються повторно, бо вони вже є в топіку подій.
 */
public final class CommandProcessor {

    private final MatchingEngine engine;
    private final SnapshotStore snapshots;
    private final EventPublisher publisher;
    private final Clock clock;
    private final int snapshotEveryCommands;
    private final Duration snapshotInterval;
    private final Duration deduplicationWindow;
    private final Map<Integer, PartitionState> partitions = new HashMap<>();
    private final List<ProcessedCommandListener> listeners = new CopyOnWriteArrayList<>();
    private final System.Logger log = System.getLogger(CommandProcessor.class.getName());

    public CommandProcessor(MatchingEngine engine, SnapshotStore snapshots, EventPublisher publisher, Clock clock,
                            int snapshotEveryCommands, Duration snapshotInterval, Duration deduplicationWindow) {
        if (snapshotEveryCommands <= 0) {
            throw new IllegalArgumentException("snapshotEveryCommands must be positive");
        }
        this.engine = Objects.requireNonNull(engine, "engine");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.publisher = Objects.requireNonNull(publisher, "publisher");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.snapshotEveryCommands = snapshotEveryCommands;
        this.snapshotInterval = Objects.requireNonNull(snapshotInterval, "snapshotInterval");
        this.deduplicationWindow = Objects.requireNonNull(deduplicationWindow, "deduplicationWindow");
    }

    /**
     * Відновлює книги розділу з найновішого придатного знімка.
     *
     * @param committedPosition зафіксована позиція споживача: команди до неї вже опубліковані
     * @return offset, з якого треба читати журнал
     */
    public synchronized long recover(int partition, long committedPosition) {
        release(partition);
        PartitionState state = new PartitionState(committedPosition, clock.instant());
        Optional<PartitionSnapshot> snapshot = snapshots.findLatest(partition, committedPosition);
        snapshot.ifPresent(found -> {
            found.books().forEach(book -> {
                engine.restore(book);
                state.instruments.add(book.instrumentId());
            });
            state.lastOffset = found.journalOffset();
        });
        partitions.put(partition, state);
        return state.lastOffset + 1;
    }

    /** Вилучає книги розділу, переданого іншому екземпляру. */
    public synchronized void release(int partition) {
        PartitionState state = partitions.remove(partition);
        if (state != null) {
            state.instruments.forEach(engine::remove);
        }
    }

    public synchronized void process(int partition, long offset, UUID instrumentId, EngineCommand command) {
        PartitionState state = partitions.computeIfAbsent(partition, p -> new PartitionState(0, clock.instant()));
        if (offset <= state.lastOffset) {
            return;
        }
        snapshotIfDue(partition, state);

        Optional<RestingOrder> before = Optional.empty();
        Optional<KnownOrder> known = Optional.empty();
        if (command instanceof CancelOrder cancel) {
            Optional<OrderBook> book = engine.book(instrumentId);
            before = book.flatMap(b -> b.restingOrder(cancel.orderId()));
            known = book.flatMap(b -> b.knownOrder(cancel.orderId()));
        }
        MatchResult result = engine.handle(instrumentId, command);
        if (engine.book(instrumentId).isPresent()) {
            state.instruments.add(instrumentId);
        }
        if (command instanceof PlaceOrder place && place.submittedAt() != null
                && (state.lastSubmittedAt == null || place.submittedAt().isAfter(state.lastSubmittedAt))) {
            state.lastSubmittedAt = place.submittedAt();
        }
        state.lastOffset = offset;
        state.commandsSinceSnapshot++;

        if (offset >= state.replayUntil) {
            publisher.publish(result.events());
            notifyListeners(new CommandOutcome(instrumentId, command, result, before, known));
        }
    }

    /** Позначає offset обробленим без зміни книг (наприклад, команду перенесено в DLQ). */
    public synchronized void skip(int partition, long offset) {
        PartitionState state = partitions.computeIfAbsent(partition, p -> new PartitionState(0, clock.instant()));
        state.lastOffset = Math.max(state.lastOffset, offset);
    }

    /** {@code true}, якщо всі призначені розділи дочитано до зафіксованої позиції. */
    public synchronized boolean caughtUp() {
        return partitions.values().stream().allMatch(state -> state.lastOffset + 1 >= state.replayUntil);
    }

    /** Готовність до обробки нових команд: розділи призначено, відтворення журналу завершено. */
    public synchronized boolean isReady() {
        return !partitions.isEmpty() && caughtUp();
    }

    public synchronized Optional<BookSnapshot> snapshot(UUID instrumentId) {
        return engine.snapshot(instrumentId);
    }

    public synchronized Optional<Long> lastOffset(int partition) {
        return Optional.ofNullable(partitions.get(partition)).map(state -> state.lastOffset);
    }

    /** Реєструє спостерігача команд, застосованих у режимі реального часу. */
    public void addListener(ProcessedCommandListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    public synchronized List<RestingOrder> activeOrders(UUID instrumentId, UUID ownerId) {
        return engine.book(instrumentId).map(book -> book.ordersOf(ownerId)).orElse(List.of());
    }

    public synchronized Optional<RestingOrder> restingOrder(UUID instrumentId, UUID orderId) {
        return engine.book(instrumentId).flatMap(book -> book.restingOrder(orderId));
    }

    public synchronized List<PriceLevel> depth(UUID instrumentId, Side side, int levels) {
        return engine.book(instrumentId).map(book -> book.depth(side, levels)).orElse(List.of());
    }

    private void notifyListeners(CommandOutcome outcome) {
        for (ProcessedCommandListener listener : listeners) {
            try {
                listener.onProcessed(outcome);
            } catch (RuntimeException e) {
                log.log(System.Logger.Level.WARNING, "Listener failed: " + e.getClass().getSimpleName());
            }
        }
    }

    private void snapshotIfDue(int partition, PartitionState state) {
        boolean byCount = state.commandsSinceSnapshot >= snapshotEveryCommands;
        boolean byTime = state.commandsSinceSnapshot > 0
                && !clock.instant().isBefore(state.lastSnapshotAt.plus(snapshotInterval));
        if (state.lastOffset < 0 || !(byCount || byTime)) {
            return;
        }
        List<BookSnapshot> books = new ArrayList<>();
        for (UUID instrumentId : state.instruments) {
            if (state.lastSubmittedAt != null) {
                engine.forgetInactiveOrdersSubmittedBefore(instrumentId,
                        state.lastSubmittedAt.minus(deduplicationWindow));
            }
            engine.snapshot(instrumentId).ifPresent(books::add);
        }
        if (!books.isEmpty()) {
            snapshots.save(new PartitionSnapshot(partition, state.lastOffset, books));
        }
        state.commandsSinceSnapshot = 0;
        state.lastSnapshotAt = clock.instant();
    }

    private static final class PartitionState {
        private final long replayUntil;
        private final Set<UUID> instruments = new HashSet<>();
        private long lastOffset = -1;
        private int commandsSinceSnapshot;
        private Instant lastSnapshotAt;
        private Instant lastSubmittedAt;

        private PartitionState(long replayUntil, Instant now) {
            this.replayUntil = replayUntil;
            this.lastSnapshotAt = now;
        }
    }
}
