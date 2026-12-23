package chnu.edu.matching;

import chnu.edu.matching.command.PlaceOrder;
import java.time.Instant;
import java.util.List;
import java.util.SplittableRandom;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * Бенчмарк ядра рушія для SRS-NFR-PERF-03 (≥ 100 000 заявок/с на книгу, p99 ≤ 1 мс у межах процесу).
 *
 * <p>Потік змішаних заявок для однієї книги: сторони 50/50, лімітні ({@code limitShare}) і ринкові
 * заявки, ціни лімітних заявок — у коридорі ±1 % від 100,00 грн з кроком 0,10 грн, кількість від 1 до 20,
 * 100 власників. Перед кожною ітерацією книга наповнюється 10 000 лімітних заявок, щоб ринкові заявки
 * мали ліквідність. Команди генеруються до вимірювання; один виклик бенчмарку — одна заявка.
 */
@State(Scope.Thread)
@BenchmarkMode({Mode.Throughput, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class MatchingEngineBenchmark {

    private static final UUID INSTRUMENT = new UUID(1, 1);
    private static final Instant SUBMITTED_AT = Instant.parse("2027-01-15T10:00:00Z");
    private static final int COMMANDS = 4_000_000;
    private static final int PRELOAD = 10_000;

    @Param({"0.8"})
    public double limitShare;

    private List<UUID> owners;
    private PlaceOrder[] commands;
    private MatchingEngine engine;
    private int next;
    private long idSeed;

    @Setup(Level.Trial)
    public void generate() {
        SplittableRandom random = new SplittableRandom(2027);
        owners = IntStream.range(0, 100).mapToObj(i -> new UUID(7, i)).toList();
        commands = new PlaceOrder[COMMANDS];
        for (int i = 0; i < COMMANDS; i++) {
            commands[i] = command(random, i, random.nextDouble() < limitShare);
        }
    }

    @Setup(Level.Iteration)
    public void freshBook() {
        engine = new MatchingEngine();
        SplittableRandom random = new SplittableRandom(++idSeed);
        for (int i = 0; i < PRELOAD; i++) {
            engine.handle(INSTRUMENT, PlaceOrder.limit(new UUID(idSeed << 32, i), owners.get(random.nextInt(100)),
                    i % 2 == 0 ? Side.BUY : Side.SELL, 10_000 + (i % 2 == 0 ? -10 : 10) * (1 + random.nextInt(10)),
                    1 + random.nextInt(20), SUBMITTED_AT));
        }
        next = 0;
    }

    @Benchmark
    public MatchResult placeOrder() {
        if (next == COMMANDS) {
            freshBook();
        }
        return engine.handle(INSTRUMENT, commands[next++]);
    }

    private PlaceOrder command(SplittableRandom random, int i, boolean limit) {
        UUID orderId = new UUID(Long.MAX_VALUE, i);
        UUID owner = owners.get(random.nextInt(owners.size()));
        Side side = random.nextBoolean() ? Side.BUY : Side.SELL;
        long quantity = 1 + random.nextInt(20);
        if (!limit) {
            return PlaceOrder.market(orderId, owner, side, quantity, SUBMITTED_AT);
        }
        long price = 9_900 + 10L * random.nextInt(21);
        return PlaceOrder.limit(orderId, owner, side, price, quantity, SUBMITTED_AT);
    }
}
