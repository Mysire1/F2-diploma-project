package chnu.edu.scoring.domain;

import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;

/**
 * Бенчмарк SRS-NFR-PERF-05: моделювання 10 000 сценаріїв Монте-Карло для однієї кампанії повинно
 * виконуватися не довше 2 с (p95). Один виклик — повне моделювання з новим seed.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class MonteCarloBenchmark {

    private final ReturnSimulation.Parameters parameters =
            new ReturnSimulation.Parameters(1_500, 20_000, 2_000, 1_500, 800, 3_000);
    private long seed;

    @Benchmark
    public ReturnSimulation.Result simulateCampaign() {
        return ReturnSimulation.simulate(parameters, ReturnSimulation.DEFAULT_SCENARIOS, ++seed);
    }
}
